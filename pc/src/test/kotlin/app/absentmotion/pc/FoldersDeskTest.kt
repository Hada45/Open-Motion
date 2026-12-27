package app.absentmotion.pc

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.desk.DeskBack
import app.absentmotion.library.Folder
import app.absentmotion.model.Scene
import app.absentmotion.ui.editor.LocalTablet
import app.absentmotion.ui.editor.LocalWide
import app.absentmotion.ui.home.HomeScreen
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Palette
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.TestName
import java.awt.Color
import java.awt.GradientPaint
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class FoldersDeskTest {
    @get:Rule val temp = TemporaryFolder()
    @get:Rule val test = TestName()
    private val shots = File("build/ui-shots/folders").absoluteFile.also { it.mkdirs() }
    private val saved = listOf("am.data", "am.onboarding", "am.whatsNew").associateWith { System.getProperty(it) }
    private val commandKey = if (System.getProperty("os.name").lowercase().contains("mac")) Key.MetaLeft else Key.CtrlLeft
    private val opened = ArrayList<String>()

    @Before fun fresh() {
        System.setProperty("am.data", temp.newFolder("data").path)
        System.setProperty("am.onboarding", "done")
        System.setProperty("am.whatsNew", "off")
    }

    @After fun restore() {
        for ((key, value) in saved) if (value == null) System.clearProperty(key) else System.setProperty(key, value)
        Am.palette = Palette.AbsentMotion
    }

    private fun DeskAppState.add(title: String, days: Int = 0, element: Boolean = false): String {
        val id = store.create(Scene.create(title, 1080, 1350, 30, 0xFF000000.toInt()).let { if (element) Scene(it.node.with("type", "element")) else it })
        val hue = (title.hashCode() and 0xFF) / 255f
        val picture = BufferedImage(205, 256, BufferedImage.TYPE_INT_RGB)
        picture.createGraphics().apply {
            paint = GradientPaint(0f, 0f, Color.getHSBColor(hue, .65f, .95f), 205f, 256f, Color.getHSBColor(hue + .15f, .8f, .55f))
            fillRect(0, 0, 205, 256)
            color = Color(255, 255, 255, 170)
            fillOval(60, 80, 90, 90)
            dispose()
        }
        val file = store.thumbnailFile(id)
        ImageIO.write(picture, "png", file)
        File(file.parentFile, "$id.xml").setLastModified(System.currentTimeMillis() - days * 86_400_000L)
        return id
    }

    private fun DeskAppState.folder(name: String): Folder? = store.folders.all.firstOrNull { it.name == name }

    private fun ComposeUiTest.settle(ms: Long = 250) { mainClock.advanceTimeBy(ms); waitForIdle() }

    private fun ComposeUiTest.count(text: String) = onAllNodesWithText(text).fetchSemanticsNodes(atLeastOneRootRequired = false).size

    private fun ComposeUiTest.until(what: String, done: () -> Boolean) { waitUntil(what, 10_000, done); settle() }

    private fun ComposeUiTest.seen(text: String) = until("\"$text\" is on the screen") { count(text) > 0 }

    private fun ComposeUiTest.gone(text: String) = until("\"$text\" is gone") { count(text) == 0 }

    private fun ComposeUiTest.named(name: String) = onAllNodesWithContentDescription(name).onFirst()

    private fun ComposeUiTest.explained(body: ComposeUiTest.() -> Unit) = try { body() } catch (e: Throwable) {
        runCatching { shot("failed-${test.methodName}") }
        val texts = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes(atLeastOneRootRequired = false).flatMap { it.config[SemanticsProperties.Text] }
        throw AssertionError("${e.message?.lineSequence()?.first()} | keyboard: ${keyboard()} | on the screen: ${texts.joinToString(" | ")}", e)
    }

    private fun ComposeUiTest.keyboard(): String = onAllNodes(isFocused()).fetchSemanticsNodes(atLeastOneRootRequired = false).joinToString { node ->
        "${node.config.getOrNull(SemanticsProperties.Text) ?: node.config.getOrNull(SemanticsProperties.ContentDescription)} at ${node.boundsInRoot}"
    }.ifEmpty { "nowhere" }

    private fun ComposeUiTest.key(key: Key) = onAllNodes(isRoot()).onFirst().performKeyInput { pressKey(key) }

    private fun ComposeUiTest.place(text: String): Rect = onAllNodesWithText(text).onFirst().fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.type(text: String) = onAllNodes(hasSetTextAction()).onLast().performTextReplacement(text)

    private fun ComposeUiTest.shot(name: String) {
        settle(450)
        ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", shots.resolve("$name.png"))
    }

    private fun home(app: DeskAppState, w: Int = 400, h: Int = 860, tablet: Boolean = false, body: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(size = Size(w.toFloat(), h.toFloat())) {
        setContent { CompositionLocalProvider(LocalWide provides tablet, LocalTablet provides tablet) { HomeScreen(app.store, app.settings, onOpen = { opened += it }) } }
        explained {
            seen("Projects")
            onAllNodesWithText("Projects").onFirst().performClick()
            settle()
            body()
        }
    }

    private fun desk(app: DeskAppState, w: Int = 1280, h: Int = 800, body: ComposeUiTest.() -> Unit) = runSkikoComposeUiTest(size = Size(w.toFloat(), h.toFloat())) {
        setContent { DeskApp(app) }
        explained {
            seen("Projects")
            body()
        }
    }

    private fun ComposeUiTest.nothingAboutFolders() {
        for (text in listOf("Move to folder", "New folder", "No folder", "Delete folder")) assertEquals(text, 0, count(text))
        onAllNodesWithContentDescription("Folder").assertCountEquals(0)
    }

    @Test fun aPhoneMakesAFolderFillsItAndLosesNothingWhenItIsDeleted() {
        val app = DeskAppState()
        for ((i, title) in listOf("Intro", "Party", "Holiday", "Oldest").withIndex()) app.add(title, i)
        home(app) {
            seen("Intro")
            nothingAboutFolders()
            val sort = place("Sort by Date")
            onNodeWithText("Party").performTouchInput { longClick() }
            seen("1 selected")
            seen("Move to folder")
            named("Close").performClick()
            gone("1 selected")

            named("More").performClick()
            seen("Move to folder")
            assertTrue(place("Move to folder").top >= place("Pin to top").bottom)
            shot("phone-1-menu")
            onNodeWithText("Move to folder").performClick()
            seen("New folder")
            onNodeWithText("Done").assertIsDisplayed().performClick()
            assertTrue(app.store.folders.all.isEmpty())
            type("🎬 Work")
            shot("phone-2-name")
            onNodeWithText("Done").performClick()
            until("the folder holds Intro") { app.folder("🎬 Work")?.items?.size == 1 }
            seen("1 item")
            assertEquals(0, count("Intro"))
            shot("phone-3-folder")

            onNodeWithText("🎬 Work").performClick()
            seen("Intro")
            assertEquals(0, count("Party"))
            assertEquals(0, count("Your projects"))
            assertEquals(sort, place("Sort by Date"))
            shot("phone-4-open")
            named("Back").performClick()
            seen("Your projects")
            onNodeWithText("🎬 Work").performClick()
            gone("Party")
            runOnIdle { assertTrue(DeskBack.back()) }
            seen("Party")

            onNodeWithText("Party").performTouchInput { longClick() }
            onNodeWithText("Holiday").performClick()
            seen("2 selected")
            onNodeWithText("🎬 Work").performClick()
            seen("2 selected")
            shot("phone-5-select")
            onNodeWithText("Move to folder").performClick()
            seen("No folder")
            shot("phone-6-choose")
            onAllNodesWithText("🎬 Work").onLast().performClick()
            until("all three are in the folder") { app.folder("🎬 Work")?.items?.size == 3 }
            seen("3 items")
            assertEquals(0, count("2 selected"))

            named("More").performClick()
            seen("Delete folder")
            shot("phone-7-folder-menu")
            onNodeWithText("Rename").performClick()
            settle()
            type("Clips")
            onAllNodes(hasSetTextAction()).onLast().performImeAction()
            until("the folder has its new name") { app.folder("Clips") != null }
            named("More").performClick()
            seen("Delete folder")
            onNodeWithText("Delete folder").performClick()
            seen("Delete this folder?")
            shot("phone-8-delete")
            onAllNodesWithText("Delete").onLast().performClick()
            until("the folder is deleted") { app.store.folders.all.isEmpty() }
            for (title in listOf("Intro", "Party", "Holiday", "Oldest")) seen(title)
            assertEquals(4, app.store.list().size)
        }
    }

    @Test fun aPhoneFindsProjectsInEveryFolderAndHasAWayOutOfAnEmptyOne() {
        val app = DeskAppState()
        val inside = app.add("Holiday in Rome")
        app.add("Holiday at home", 1)
        app.store.folders.create("Work", assets = false, listOf(inside))
        app.store.folders.create("Empty", assets = false, emptyList())
        home(app) {
            seen("Work")
            onNodeWithText("Empty").performClick()
            seen("This folder is empty")
            shot("phone-9-empty")
            onNodeWithText("Back").performClick()
            seen("Your projects")
            onNodeWithText("Empty").performClick()
            seen("This folder is empty")
            named("Search").performClick()
            settle()
            type("holiday")
            seen("Holiday in Rome")
            seen("Holiday at home")
            assertEquals(1, count("Work"))
            shot("phone-10-search")
            type("work")
            gone("Holiday in Rome")
            onAllNodesWithText("Work").onFirst().performClick()
            seen("Holiday in Rome")
            assertEquals(0, count("Holiday at home"))
            assertEquals(app.folder("Work")!!.id, app.store.folders.open)
        }
    }

    @Test fun theLastProjectIsNeverUnderThePill() {
        val app = DeskAppState()
        for (i in 1..12) app.add("Project $i", i)
        app.store.folders.create("Work", assets = false, listOf(app.add("Inside")))
        home(app) {
            seen("Project 1")
            onNodeWithText("Project 1").performTouchInput { longClick() }
            seen("1 selected")
            val list = onNode(hasScrollToNodeAction() and hasAnyDescendant(hasText("Project 1")))
            list.performScrollToNode(hasText("Project 12"))
            list.performTouchInput { swipeUp(startY = centerY, endY = top) }
            settle()
            assertTrue("${place("Project 12")} above ${place("Move to folder")}", place("Project 12").bottom <= place("Move to folder").top)
            shot("phone-11-end-of-the-list")
        }
    }

    @Test fun newProjectsAndCopiesMadeInAFolderStayInItUntilThePageChanges() {
        val app = DeskAppState()
        app.store.folders.create("Work", assets = false, listOf(app.add("Intro")))
        home(app) {
            seen("Work")
            onNodeWithText("Work").performClick()
            seen("Intro")
            named("More").performClick()
            seen("Duplicate")
            onNodeWithText("Duplicate").performClick()
            seen("Intro Copy")
            assertEquals(2, app.folder("Work")!!.items.size)
            named("New project").performClick()
            seen("CREATE PROJECT")
            onNodeWithText("CREATE PROJECT").performClick()
            until("the new project opens") { opened.size == 1 }
            assertEquals(3, app.folder("Work")!!.items.size)
            assertTrue(opened.single() in app.folder("Work")!!.items)
            onNodeWithText("Assets").performClick()
            settle()
            onAllNodesWithText("Projects").onFirst().performClick()
            seen("Your projects")
            assertNull(app.store.folders.open)
        }
    }

    private fun ComposeUiTest.click(title: String, more: Boolean = false, pause: Long = 700) {
        val at = place(title).center
        onAllNodes(isRoot()).onFirst().performMultiModalInput {
            if (more) key { keyDown(commandKey) }
            mouse { moveTo(at); press(); release() }
            if (more) key { keyUp(commandKey) }
        }
        settle(pause)
    }

    @Test fun aRightClickOnOneOfSeveralQuicklyChosenProjectsKeepsThemChosen() {
        val app = DeskAppState()
        for (title in listOf("Three", "Two", "One")) app.add(title)
        desk(app) {
            seen("One")
            click("One", pause = 100)
            click("Two", more = true)
            onNodeWithText("Two").performMouseInput { rightClick() }
            seen("Delete 2 chosen")
            onNodeWithText("Move to folder").performClick()
            seen("New folder")
            type("Both")
            onAllNodes(hasSetTextAction()).onLast().performImeAction()
            until("both are in the folder") { app.folder("Both")?.items?.size == 2 }
        }
    }

    @Test fun computersOpenAndLeaveFoldersWithTheKeyboard() {
        val app = DeskAppState()
        val inside = listOf("Beta", "Alpha").map { app.add(it) }
        app.add("Loose")
        app.store.folders.create("Work", assets = false, inside)
        desk(app) {
            seen("2 items")
            click("Work")
            key(Key.Enter)
            seen("Alpha")
            named("Back").assertIsDisplayed()
            shot("desk-5-open")
            key(Key.Backspace)
            seen("Loose")
            key(Key.Enter)
            gone("Loose")
            runOnIdle { assertTrue(DeskBack.back()) }
            seen("Loose")
            key(Key.Delete)
            seen("Delete this folder?")
            shot("desk-6-delete")
            runOnIdle { assertTrue(DeskBack.back()) }
            gone("Delete this folder?")
            onNodeWithText("Work").performMouseInput { doubleClick() }
            seen("Alpha")
            click("Alpha")
            key(Key.Backspace)
            seen("Delete this project?")
            runOnIdle { assertTrue(DeskBack.back()) }
            gone("Delete this project?")
            assertEquals(inside.toSet(), app.folder("Work")!!.items)
            assertEquals(3, app.store.list().size)
        }
    }

    @Test fun computersDragProjectsIntoFolders() {
        val app = DeskAppState()
        for (title in listOf("Delta", "Gamma", "Beta", "Alpha")) app.add(title)
        desk(app) {
            seen("Alpha")
            nothingAboutFolders()
            val root = onAllNodes(isRoot()).onFirst()
            fun carry(title: String, to: String, picture: String? = null) {
                val from = place(title).center
                val end = place(to).center
                root.performMouseInput { moveTo(from); press() }
                settle(48)
                for (i in 1..5) { root.performMouseInput { moveTo(from + (end - from) * (i / 5f)) }; settle(32) }
                picture?.let { shot(it) }
                root.performMouseInput { release() }
                settle(400)
            }
            onNodeWithText("Alpha").performMouseInput { rightClick() }
            seen("Move to folder")
            assertTrue(place("Move to folder").top >= place("Pin to top").bottom)
            shot("desk-1-menu")
            onNodeWithText("Move to folder").performClick()
            seen("New folder")
            type("Work")
            shot("desk-2-name")
            onAllNodes(hasSetTextAction()).onLast().performImeAction()
            until("the folder holds Alpha") { app.folder("Work")?.items?.size == 1 }
            seen("1 item")

            carry("Beta", "Gamma")
            assertEquals(1, app.folder("Work")!!.items.size)
            assertEquals(3, listOf("Beta", "Gamma", "Delta").count { count(it) == 1 })
            carry("Beta", "Work", "desk-3-drag")
            until("Beta is in the folder") { app.folder("Work")!!.items.size == 2 }
            seen("2 items")

            click("Gamma")
            click("Delta", more = true)
            onNodeWithText("Delta").performMouseInput { rightClick() }
            seen("Delete 2 chosen")
            assertTrue(place("Move to folder").top >= place("Delete 2 chosen").bottom)
            runOnIdle { assertTrue(DeskBack.back()) }
            settle()
            carry("Delta", "Work", "desk-4-drag-several")
            until("both chosen projects are in the folder") { app.folder("Work")!!.items.size == 4 }
            seen("4 items")

            click("Work")
            key(Key.Enter)
            seen("Alpha")
            assertEquals(4, app.folder("Work")!!.items.size)
            assertEquals(4, app.store.list().size)
        }
    }

    private fun inLightAndDark(show: (DeskAppState, String) -> Unit) {
        val app = DeskAppState()
        val ids = listOf("Birthday", "Beach", "City at night", "Skate edit", "Logo reveal", "Music video", "Trailer", "Recap").mapIndexed { i, title -> app.add(title, i / 3) }
        val assets = listOf("Arrow", "Lower third", "Sticker").map { app.add(it, element = true) }
        app.store.folders.create("🎬 Clips", assets = false, ids.take(4))
        app.store.folders.create(LONG, assets = false, ids.subList(4, 6))
        app.store.folders.create("مشاريع العمل", assets = false, emptyList())
        app.store.folders.create("Titles", assets = true, assets.take(2))
        app.settings.togglePin(ids[7])
        for ((theme, look) in listOf("AbsentMotion" to "light", "Dark" to "dark")) {
            app.settings.theme = theme
            app.store.folders.open = null
            show(app, look)
        }
    }

    private fun ComposeUiTest.pages(look: String) {
        seen("🎬 Clips")
        shot("$look-list")
        onNodeWithText("🎬 Clips").performClick()
        seen("Birthday")
        assertEquals(0, count("Trailer"))
        shot("$look-open")
        onNodeWithText("Assets").performClick()
        seen("Titles")
        shot("$look-assets")
    }

    @Test fun picturesOfThePhone() = inLightAndDark { app, look -> home(app) { pages("$look-phone") } }

    @Test fun picturesOfTheTablet() = inLightAndDark { app, look -> home(app, 1100, 800, tablet = true) { pages("$look-tablet") } }

    @Test fun picturesOfTheComputer() = inLightAndDark { app, look ->
        desk(app) {
            seen("🎬 Clips")
            shot("$look-desk-list")
            onNodeWithText(LONG).performMouseInput { doubleClick() }
            seen("Logo reveal")
            shot("$look-desk-open")
        }
    }

    private companion object { const val LONG = "Clients and other very long names that never fit on a card" }
}
