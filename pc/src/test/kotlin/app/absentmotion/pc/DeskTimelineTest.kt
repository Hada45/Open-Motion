package app.absentmotion.pc

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.audio.BeatHit
import app.absentmotion.editor.applyBeatMarkers
import app.absentmotion.editor.beatFrame
import app.absentmotion.desk.DeskAppState
import app.absentmotion.desk.DeskBack
import app.absentmotion.desk.DeskKeys
import app.absentmotion.editor.MultiSelect
import app.absentmotion.editor.deleteSelected
import app.absentmotion.editor.toggleBookmark
import app.absentmotion.model.Scene
import app.absentmotion.model.trimmedTo
import app.absentmotion.model.withTracksTimeline
import app.absentmotion.ui.editor.DeskDrop
import app.absentmotion.ui.editor.DeskTimelineControls
import app.absentmotion.ui.editor.DeskRuler
import app.absentmotion.ui.editor.LocalWide
import app.absentmotion.ui.editor.RowPart
import app.absentmotion.ui.editor.TimeScale
import app.absentmotion.ui.editor.Timeline
import app.absentmotion.ui.editor.TimelineIcons
import app.absentmotion.ui.editor.TimelineStyles
import app.absentmotion.ui.editor.TimelineView
import app.absentmotion.ui.editor.drawTimeline
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class DeskTimelineTest {
    private val commandKey = if (System.getProperty("os.name").lowercase().contains("mac")) Key.MetaLeft else Key.CtrlLeft

    @Before @After fun resetHeader() { DeskTimelineControls.headerDp = 180f }

    @Test fun boxSelectionKeepsItsStartRowWhileTheTimelineScrolls() {
        System.setProperty("am.data", File("build/timeline-data-box").absolutePath)
        val app = DeskAppState()
        val shapes = (1..40).joinToString("") { """<shape id="${9000 + it}" label="S$it" startTime="0" endTime="999" fillType="color" mediaFillMode="fill" s=".rect"><fillColor value="#ff1d6bd6" /></shape>""" }
        val id = app.store.create(Scene.parse("""<?xml version='1.0' encoding='UTF-8' ?><scene title="Many" width="1080" height="1920" totalTime="2999" fps="30" bgcolor="#ff000000">$shapes</scene>"""))
        val state = runBlocking { app.openNow(id)!! }
        val top = state.scene.layers.last().id
        runSkikoComposeUiTest(size = Size(1280f, 360f)) {
            setContent {
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                }
            }
            waitForIdle()
            runOnIdle { state.clearForTest() }
            onRoot().performMouseInput { moveTo(Offset(1100f, 52f)); press(); moveTo(Offset(220f, 200f)) }
            waitForIdle()
            val first = MultiSelect.ids.toSet()
            assertTrue("first box $first", top in first && first.size in 3..10)
            onRoot().performMouseInput { scroll(8f); moveTo(Offset(221f, 200f)) }
            waitForIdle()
            val wheeled = MultiSelect.ids.toSet()
            assertTrue("after the wheel $wheeled", top in wheeled && wheeled.containsAll(first) && wheeled.size > first.size)
            mainClock.autoAdvance = false
            onRoot().performMouseInput { moveTo(Offset(221f, 355f)) }
            mainClock.advanceTimeBy(1500)
            onRoot().performMouseInput { release() }
            mainClock.autoAdvance = true
            waitForIdle()
            val edged = MultiSelect.ids.toSet()
            assertTrue("after the edge ${edged.size}", top in edged && edged.size > wheeled.size)
            runOnIdle { state.clearForTest() }
        }
    }

    @Test fun playingDrawsTheSameTimeline() {
        System.setProperty("am.data", File("build/timeline-data-glide").absolutePath)
        val app = DeskAppState()
        val colours = listOf("", """ tag="+red"""", """ hidden="true"""", """ lock="all"""", """ clippingMask="true"""")
        val layers = (0 until 24).joinToString("") { n ->
            val keys = (0..3).joinToString("") { """<kf t="${it / 4f}" v="${100 + 90 * it},${300 - 40 * it},0"/>""" }
            """<shape id="${9000 + n}" label="Layer $n"${colours[n % 5]} startTime="${n * 180}" endTime="${n * 180 + 899 + 300 * (n % 4)}" fillType="color" mediaFillMode="fill" s=".rect"><transform><location value="0,0,0">$keys</location></transform><fillColor value="#ff1d6bb0"/></shape>"""
        }
        val id = app.store.create(Scene.parse("""<?xml version='1.0' encoding='UTF-8' ?><scene title="Glide" width="1080" height="1920" totalTime="5999" fps="30" bgcolor="#ff000000">$layers</scene>"""))
        val state = runBlocking { app.openNow(id)!! }
        val shown = mutableListOf<String>()
        for (tracks in listOf(false, true)) runSkikoComposeUiTest(size = Size(1100f, 640f)) {
            var kept = 0
            setContent {
                val density = LocalDensity.current
                val scope = rememberCoroutineScope()
                val view = remember { TimelineView(state, density, scope) }
                val measurer = rememberTextMeasurer()
                val icon = rememberVectorPainter(TimelineIcons.Eye)
                Box(Modifier.fillMaxSize().onSizeChanged { view.resizeViewport(it) }.drawWithCache {
                    kept++
                    for (part in listOf(RowPart.Moving, RowPart.Fixed)) obtainGraphicsLayer().record {
                        drawTimeline(view, measurer, TimelineStyles(null), icon, icon, listOf(icon, icon, icon), Path(), emptyMap(), emptyMap(), emptySet(), time = TimeScale(0f, 500f, 0.1f), part = part)
                    }
                    onDrawBehind {}
                })
            }
            runOnIdle { state.edit { it.withTracksTimeline(tracks) }; state.selectedId = 9004L; state.frame = 0; state.playing = true }
            waitForIdle()
            val before = kept
            for (at in 1..12) { runOnIdle { state.frame = at * 7 }; waitForIdle() }
            runOnIdle { state.playing = false; state.clearForTest() }
            if (before == 0 || kept != before) shown += "tracks $tracks: drawn ${kept - before} times again while playing"
        }
        fun off(a: java.awt.image.BufferedImage, b: java.awt.image.BufferedImage) = (0 until a.width * a.height).count { n ->
            val p = a.getRGB(n % a.width, n / a.width); val q = b.getRGB(n % a.width, n / a.width)
            listOf(0, 8, 16).any { kotlin.math.abs((p shr it and 255) - (q shr it and 255)) > 2 }
        }
        for (tracks in listOf(false, true)) runSkikoComposeUiTest(size = Size(1100f, 640f)) {
            setContent {
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                }
            }
            runOnIdle { state.edit { it.withTracksTimeline(tracks) } }
            fun picture(): java.awt.image.BufferedImage { waitForIdle(); return onRoot().captureToImage().toAwtImage() }
            fun settled(): java.awt.image.BufferedImage {
                var last = picture()
                for (i in 1..60) { Thread.sleep(60); val next = picture(); if (off(last, next) == 0) return next; last = next }
                error("the timeline never comes to rest")
            }
            for (chosen in listOf(null, 9004L, 9013L)) for (at in listOf(0, 20, 47, 130)) {
                runOnIdle { state.clearForTest(); state.selectedId = chosen; state.frame = at }
                val still = settled()
                runOnIdle { state.playing = true }
                waitForIdle()
                repeat(3) {
                    runOnIdle { state.frame = at + 1 }
                    waitForIdle()
                    runOnIdle { state.frame = at }
                    waitForIdle()
                }
                val wrong = off(still, picture())
                runOnIdle { state.playing = false }
                if (wrong > 30) shown += "tracks $tracks chosen $chosen frame $at: $wrong pixels"
            }
        }
        assertEquals(emptyList<String>(), shown)
    }

    @Test fun lightCopyMarksAreNotKeptInTheGlidingStrip() {
        System.setProperty("am.data", File("build/timeline-data-marks").absolutePath)
        val app = DeskAppState()
        val id = app.store.create(Scene.parse("""<?xml version='1.0' encoding='UTF-8' ?><scene title="Marks" width="1080" height="1920" totalTime="2999" fps="30" bgcolor="#ff000000"><shape id="9001" label="Clip" startTime="0" endTime="2999" fillType="media" fillVideo="file:///nowhere/a.mp4" mediaFillMode="fill" s=".rect"/></scene>"""))
        val state = runBlocking { app.openNow(id)!! }
        for (tracks in listOf(false, true)) runSkikoComposeUiTest(size = Size(1100f, 300f)) {
            var part by mutableStateOf(RowPart.Moving)
            var marked by mutableStateOf(false)
            setContent {
                val density = LocalDensity.current
                val scope = rememberCoroutineScope()
                val view = remember { TimelineView(state, density, scope) }
                val measurer = rememberTextMeasurer()
                val icon = rememberVectorPainter(TimelineIcons.Eye)
                Canvas(Modifier.fillMaxSize().onSizeChanged { view.resizeViewport(it) }) {
                    drawTimeline(view, measurer, TimelineStyles(null), icon, icon, listOf(icon, icon, icon), Path(), emptyMap(), emptyMap(), if (marked) setOf("file:///nowhere/a.mp4") else emptySet(), time = TimeScale(0f, 500f, 0.1f), part = part)
                }
            }
            runOnIdle { state.edit { it.withTracksTimeline(tracks) }; state.selectedId = null }
            fun picture(at: RowPart, proxied: Boolean): List<Int> {
                runOnIdle { part = at; marked = proxied }
                waitForIdle()
                val image = onRoot().captureToImage().toAwtImage()
                return image.getRGB(0, 0, image.width, image.height, null, 0, image.width).toList()
            }
            assertEquals("tracks $tracks: the strip keeps a mark", picture(RowPart.Moving, false), picture(RowPart.Moving, true))
            assertTrue("tracks $tracks: no mark on top", picture(RowPart.Live, false) != picture(RowPart.Live, true))
        }
    }

    @Test fun theBeatsOfAClipAreCountedOnceAndANameStaysWithItsBeat() {
        System.setProperty("am.data", File("build/beat-marks-data").apply { deleteRecursively() }.absolutePath)
        val app = DeskAppState()
        val state = runBlocking { app.openNow(app.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText())))!! }
        val layer = state.scene.layers.first()
        val length = layer.endTime - layer.startTime
        val beats = ((0..length step 500) + (length + 400)).map { BeatHit(it.toDouble(), 1f) }
        val shown = beats.count { state.scene.beatFrame(layer, it.atMs) != null }
        assertTrue(shown in 2 until beats.size)
        assertEquals(shown, state.applyBeatMarkers(layer, beats))
        val second = state.scene.bookmarks[1]
        state.edit { it.withBookmarkDetails(second, "Drop", "#FF0000") }
        assertEquals(shown, state.applyBeatMarkers(layer, beats))
        assertEquals("Drop", state.scene.bookmarkMarks.single { it.t == second }.name)
        state.applyBeatMarkers(layer, beats.filterIndexed { i, _ -> i != 1 })
        assertTrue(state.scene.bookmarkMarks.none { it.name == "Drop" })
    }

    @Test fun mouseEditingAndScreenshots() {
        for (width in listOf(1280, 2560)) {
            System.setProperty("am.data", File("build/timeline-data-$width").absolutePath)
            val app = DeskAppState()
            val id = app.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText()))
            val state = runBlocking { app.openNow(id)!! }
            val topId = state.scene.layers.last().id
            runSkikoComposeUiTest(size = Size(width.toFloat(), 700f)) {
                setContent {
                    CompositionLocalProvider(LocalWide provides true) {
                        Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                    }
                }
                waitForIdle()
                val shots = File("build/ui-shots/timeline").also { it.mkdirs() }
                val first = onRoot().captureToImage().toAwtImage()
                ImageIO.write(first, "png", shots.resolve("timeline-$width.png"))
                val lit = (184..230).flatMap { x -> (2..18).map { y -> first.getRGB(x, y) } }.count { (it shr 8 and 0xFF) > 110 }
                assertTrue("ruler label pixels $lit", lit > 8)
                runOnIdle { state.timelineZoom = 100f }
                onRoot().performMouseInput { moveTo(Offset(230f, 57f)); press(); moveTo(Offset(280f, 57f)); release() }
                runOnIdle { assertTrue(state.scene.layer(topId)!!.startTime > 0); assertTrue(state.canUndo); state.undo() }
                mainClock.autoAdvance = false
                onRoot().performMouseInput { moveTo(Offset(230f, 57f)); press(); moveTo(Offset(280f, 57f)) }
                runOnIdle { assertTrue(state.scene.layer(topId)!!.startTime > 0); assertTrue(DeskBack.back()); assertEquals(0, state.scene.layer(topId)!!.startTime) }
                onRoot().performMouseInput { release() }
                mainClock.autoAdvance = true
                onRoot().performMouseInput { moveTo(Offset(480f, 57f)); press(); moveTo(Offset(430f, 57f)); release() }
                runOnIdle { assertTrue(state.scene.layer(topId)!!.endTime < 2999); state.undo(); state.clearForTest() }
                onRoot().performMouseInput { moveTo(Offset(280f, 8f)); press(); release() }
                runOnIdle { assertEquals(30, state.frame) }
                onRoot().performMouseInput { moveTo(Offset(230f, 57f)); press(); moveTo(Offset(325f, 57f)); release() }
                runOnIdle { assertEquals(30, state.scene.firstShownFrame(state.scene.layer(topId)!!.startTime)); state.undo(); state.clearForTest() }
                onRoot().performMultiModalInput {
                    key { keyDown(Key.AltLeft) }
                    mouse { moveTo(Offset(230f, 57f)); press(); moveTo(Offset(325f, 57f)); release() }
                    key { keyUp(Key.AltLeft) }
                }
                runOnIdle { assertEquals(29, state.scene.firstShownFrame(state.scene.layer(topId)!!.startTime)); state.undo(); state.clearForTest() }
                onRoot().performMouseInput { moveTo(Offset(280f, 57f)); press(); moveTo(Offset(280f, 92f)); release() }
                runOnIdle { assertTrue(state.scene.layers.last().id != topId); state.undo(); state.clearForTest() }
                onRoot().performMultiModalInput {
                    key { keyDown(commandKey) }
                    mouse { moveTo(Offset(250f, 57f)); press(); release(); moveTo(Offset(250f, 87f)); press(); release() }
                    key { keyUp(commandKey) }
                }
                runOnIdle { assertEquals(2, MultiSelect.ids.size); state.clearForTest() }
                onRoot().performMouseInput { moveTo(Offset(500f, 50f)); press(); moveTo(Offset(250f, 110f)); release() }
                runOnIdle { assertTrue("rubber selection=${MultiSelect.ids} zoom=${state.timelineZoom} frame=${state.frame}", MultiSelect.ids.size >= 2); state.clearForTest() }
                onRoot().performMouseInput { moveTo(Offset(250f, 57f)); press(MouseButton.Secondary); release(MouseButton.Secondary) }
                runOnIdle { assertTrue(DeskBack.back()) }
                assertTrue(onAllNodesWithText("Delete").fetchSemanticsNodes().isEmpty())
                onRoot().performMouseInput { moveTo(Offset(250f, 57f)); press(MouseButton.Secondary); release(MouseButton.Secondary) }
                onNodeWithText("Delete").performClick()
                runOnIdle { assertTrue(state.scene.layer(topId) == null); state.undo(); assertTrue(state.scene.layer(topId) != null) }
            }
            MultiSelect.clear()
            app.engine.close()
        }
    }

    @Test fun pastTheEnd() {
        System.setProperty("am.data", File("build/timeline-end-data").absolutePath)
        val app = DeskAppState()
        val id = app.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText()))
        val state = runBlocking { app.openNow(id)!! }
        val topId = state.scene.layers.last().id
        runSkikoComposeUiTest(size = Size(1280f, 400f)) {
            setContent {
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                }
            }
            val shots = File("build/ui-shots/timeline").also { it.mkdirs() }
            val end = state.scene.totalTime
            runOnIdle { state.timelineZoom = 400f }
            waitForIdle()
            val before = onRoot().captureToImage().toAwtImage()
            onRoot().performMouseInput { moveTo(Offset(700f, 300f)); repeat(40) { scroll(2f, androidx.compose.ui.test.ScrollWheel.Horizontal) } }
            waitForIdle()
            val panned = onRoot().captureToImage().toAwtImage()
            ImageIO.write(panned, "png", shots.resolve("timeline-past-end.png"))
            assertTrue("right", before.getRGB(1270, 300) != panned.getRGB(1270, 300))
            assertTrue("mid", before.getRGB(900, 57) != panned.getRGB(900, 57))
            val lit = (184..1270).count { x -> (2..18).any { y -> (panned.getRGB(x, y) shr 8 and 0xFF) > 110 } }
            assertTrue("ruler pixels $lit", lit > 20)
            runOnIdle { DeskTimelineControls.fit?.invoke(); state.timelineZoom = 100f }
            waitForIdle()
            onRoot().performMouseInput { moveTo(Offset(230f, 57f)); press(); moveTo(Offset(1000f, 57f)); release() }
            runOnIdle {
                assertTrue(state.scene.totalTime > end)
                assertTrue(state.scene.layer(topId)!!.startTime > end / 2)
                state.undo()
                assertEquals(end, state.scene.totalTime)
                assertEquals(0, state.scene.layer(topId)!!.startTime)
                state.clearForTest()
            }
            waitForIdle()
            onRoot().performMouseInput { moveTo(Offset(480f, 57f)); press(); moveTo(Offset(900f, 57f)); release() }
            runOnIdle {
                assertTrue("end ${state.scene.totalTime}", state.scene.totalTime > end)
                state.undo()
                assertEquals(end, state.scene.totalTime)
            }
        }
        MultiSelect.clear()
        app.engine.close()
    }

    @Test fun bookmarkShapes() {
        System.setProperty("am.data", File("build/timeline-mark-data").absolutePath)
        val app = DeskAppState()
        val id = app.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText()))
        val state = runBlocking { app.openNow(id)!! }
        runSkikoComposeUiTest(size = Size(1280f, 300f)) {
            setContent {
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                }
            }
            runOnIdle { state.timelineZoom = 100f; state.frame = 30; state.toggleBookmark(); state.frame = 60; state.toggleBookmark(); state.frame = 45 }
            waitForIdle()
            val shots = File("build/ui-shots/timeline").also { it.mkdirs() }
            val full = onRoot().captureToImage().toAwtImage()
            val crop = full.getSubimage(180, 0, 300, 60)
            val big = java.awt.image.BufferedImage(1200, 240, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            big.createGraphics().apply { setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR); drawImage(crop, 0, 0, 1200, 240, null); dispose() }
            ImageIO.write(big, "png", shots.resolve("timeline-bookmarks.png"))
            runOnIdle { state.frame = 60 }
            waitForIdle()
            val full2 = onRoot().captureToImage().toAwtImage()
            val crop2 = full2.getSubimage(180, 0, 300, 60)
            val big2 = java.awt.image.BufferedImage(1200, 240, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            big2.createGraphics().apply { setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR); drawImage(crop2, 0, 0, 1200, 240, null); dispose() }
            ImageIO.write(big2, "png", shots.resolve("timeline-bookmark-playhead.png"))
        }
        MultiSelect.clear()
        app.engine.close()
    }

    @Test fun rulerStepsAndLabels() {
        val fit = DeskRuler.steps(30, 0.6f)
        assertEquals(150, fit.major)
        assertEquals(15, fit.minor)
        val frames = DeskRuler.steps(30, 40f)
        assertEquals(2, frames.major)
        assertEquals(1, frames.minor)
        val mid = DeskRuler.steps(30, 4f)
        assertEquals(30, mid.major)
        assertEquals(3, mid.minor)
        assertEquals("0:05", DeskRuler.label(150, 30, 150))
        assertEquals("2:10", DeskRuler.label(30 * 130, 30, 150))
        assertEquals("1:01:40", DeskRuler.label(30 * 3700, 30, 150))
        assertEquals("00:00:07", DeskRuler.label(7, 30, 2))
    }

    @Test fun rulerScrubHeaderResizeAndReorder() {
        System.setProperty("am.data", File("build/timeline-ruler-data").absolutePath)
        val app = DeskAppState()
        val id = app.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText()))
        val state = runBlocking { app.openNow(id)!! }
        val topId = state.scene.layers.last().id
        runSkikoComposeUiTest(size = Size(1280f, 400f)) {
            setContent {
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                }
            }
            runOnIdle { state.timelineZoom = 100f }
            onRoot().performMouseInput { moveTo(Offset(250f, 8f)); press(); moveTo(Offset(400f, 8f)); release() }
            runOnIdle { assertEquals(66, state.frame) }
            onRoot().performMouseInput { moveTo(Offset(100f, 57f)); press(); moveTo(Offset(100f, 92f)); release() }
            runOnIdle { assertTrue(state.scene.layers.last().id != topId); state.undo(); state.clearForTest() }
            runOnIdle { assertTrue(DeskDrop.frameAt(Offset(220f, 100f)) != null) }
            onRoot().performMouseInput { moveTo(Offset(178f, 100f)); press(); moveTo(Offset(300f, 100f)); release() }
            runOnIdle { assertEquals(null, DeskDrop.frameAt(Offset(220f, 100f))); assertTrue(DeskDrop.frameAt(Offset(320f, 100f)) != null) }
            onRoot().performMouseInput { moveTo(Offset(30f, 20f)); press(); release() }
            runOnIdle { state.timelineZoom = 1000f; state.frame = 60; state.playing = true }
            waitForIdle()
            runOnIdle { assertTrue(DeskDrop.frameAt(Offset(400f, 100f))!! >= 60); state.playing = false }
        }
        MultiSelect.clear()
        app.engine.close()
    }

    @Test fun draggingThePlayheadPastAnEdgeScrollsTheTimeline() {
        System.setProperty("am.data", File("build/timeline-edge-data").absolutePath)
        val app = DeskAppState()
        val id = app.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText()))
        val state = runBlocking { app.openNow(id)!! }
        runSkikoComposeUiTest(size = Size(1280f, 400f)) {
            setContent {
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                }
            }
            runOnIdle { state.timelineZoom = 1000f }
            waitForIdle()
            val rightEdge = DeskDrop.frameAt(Offset(1275f, 100f))!!
            mainClock.autoAdvance = false
            onRoot().performMouseInput { moveTo(Offset(400f, 8f)); press(); moveTo(Offset(1275f, 8f)) }
            mainClock.advanceTimeBy(1000)
            val pushed = state.frame
            assertTrue("the playhead $pushed went past the edge frame $rightEdge", pushed > rightEdge + 10)
            assertTrue(DeskDrop.frameAt(Offset(400f, 100f))!! > 10)
            onRoot().performMouseInput { moveTo(Offset(185f, 8f)) }
            mainClock.advanceTimeBy(1000)
            assertTrue("the playhead went back ${state.frame} < $pushed", state.frame < pushed - 10)
            onRoot().performMouseInput { release() }
            mainClock.autoAdvance = true
            val stopped = runOnIdle { state.frame }
            mainClock.advanceTimeBy(500)
            runOnIdle { assertEquals(stopped, state.frame) }
        }
        app.engine.close()
    }

    @Test fun holdingThePlayheadAtAnEdgeSpeedsUpSoLongProjectsAreQuickToCross() {
        System.setProperty("am.data", File("build/timeline-edge-hold-data").absolutePath)
        val app = DeskAppState()
        val id = app.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText().replace("totalTime=\"2999\"", "totalTime=\"120000\"")))
        val state = runBlocking { app.openNow(id)!! }
        runSkikoComposeUiTest(size = Size(1280f, 400f)) {
            setContent {
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                }
            }
            runOnIdle { state.timelineZoom = 1000f; state.frame = state.scene.lastFrame }
            waitForIdle()
            val start = state.frame
            mainClock.autoAdvance = false
            onRoot().performMouseInput { moveTo(Offset(1000f, 8f)); press(); moveTo(Offset(60f, 8f)) }
            mainClock.advanceTimeBy(3000)
            val back = (start - state.frame) / state.scene.fps
            onRoot().performMouseInput { release() }
            mainClock.autoAdvance = true
            assertTrue("three seconds at the edge went back $back s", back >= 10)
        }
        app.engine.close()
    }

    @Test fun dragAndMenuScreenshots() {
        System.setProperty("am.data", File("build/timeline-drag-data").absolutePath)
        val app = DeskAppState()
        val id = app.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText()))
        val state = runBlocking { app.openNow(id)!! }
        runSkikoComposeUiTest(size = Size(1280f, 420f)) {
            setContent {
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                }
            }
            val shots = File("build/ui-shots/timeline").also { it.mkdirs() }
            fun shot(name: String) = ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", shots.resolve("$name.png"))
            runOnIdle { state.timelineZoom = 100f }
            onRoot().performMouseInput { moveTo(Offset(300f, 87f)) }
            waitForIdle()
            shot("timeline-hover")
            mainClock.autoAdvance = false
            onRoot().performMouseInput { moveTo(Offset(300f, 87f)); press(); moveTo(Offset(380f, 72f)); moveTo(Offset(400f, 80f)) }
            mainClock.advanceTimeBy(200)
            shot("timeline-dragging")
            onRoot().performMouseInput { release() }
            mainClock.autoAdvance = true
            runOnIdle { if (state.canUndo) state.undo(); state.clearForTest() }
            onRoot().performMouseInput { moveTo(Offset(250f, 57f)); press(); release() }
            waitForIdle()
            shot("timeline-selected")
            runOnIdle { state.clearForTest() }
            onRoot().performMouseInput { moveTo(Offset(500f, 50f)); press(); moveTo(Offset(300f, 150f)) }
            waitForIdle()
            shot("timeline-rubber")
            onRoot().performMouseInput { release() }
            onRoot().performMouseInput { moveTo(Offset(300f, 87f)); press(MouseButton.Secondary); release(MouseButton.Secondary) }
            waitForIdle()
            shot("timeline-menu")
            runOnIdle { DeskBack.back() }
            runOnIdle { state.clearForTest() }
        }
        MultiSelect.clear()
        app.engine.close()
    }

    @Test fun keyboardNudgeAndSelectAll() {
        System.setProperty("am.data", File("build/timeline-keys-data").absolutePath)
        val app = DeskAppState()
        val id = app.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText()))
        val state = runBlocking { app.openNow(id)!! }
        val layer = state.scene.layers.last()
        state.selectedId = layer.id
        runSkikoComposeUiTest(size = Size(800f, 300f)) {
            setContent {
                val focus = remember { FocusRequester() }
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().focusRequester(focus).onKeyEvent { DeskKeys.handle(app, it) }.focusable()) { Timeline(state, Modifier.fillMaxSize()) }
                }
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
            onRoot().performKeyInput { keyDown(Key.Period); keyUp(Key.Period) }
            runOnIdle { assertEquals(1, state.scene.firstShownFrame(state.scene.layer(layer.id)!!.startTime)); state.undo(); assertEquals(0, state.scene.firstShownFrame(state.scene.layer(layer.id)!!.startTime)) }
            onRoot().performKeyInput { keyDown(Key.ShiftLeft); keyDown(Key.Period); keyUp(Key.Period); keyUp(Key.ShiftLeft) }
            runOnIdle { assertEquals(10, state.scene.firstShownFrame(state.scene.layer(layer.id)!!.startTime)); state.undo() }
            val command = if (System.getProperty("os.name").lowercase().contains("mac")) Key.MetaLeft else Key.CtrlLeft
            onRoot().performKeyInput { keyDown(command); keyDown(Key.A); keyUp(Key.A); keyUp(command) }
            runOnIdle { assertEquals(state.scene.layers.size, MultiSelect.ids.size); MultiSelect.clear() }
            val fitZoom = state.timelineZoom
            onRoot().performKeyInput { keyDown(Key.Equals); keyUp(Key.Equals) }
            runOnIdle { assertTrue(state.timelineZoom > fitZoom) }
            onRoot().performKeyInput { keyDown(Key.ShiftLeft); keyDown(Key.Z); keyUp(Key.Z); keyUp(Key.ShiftLeft) }
            runOnIdle { assertEquals(fitZoom, state.timelineZoom, 0.01f) }
        }
        MultiSelect.clear()
        app.engine.close()
    }

    @Test fun wheelAndDropMapping() {
        System.setProperty("am.data", File("build/timeline-wheel-data").absolutePath)
        val app = DeskAppState()
        val id = app.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText()))
        val state = runBlocking { app.openNow(id)!! }
        runSkikoComposeUiTest(size = Size(1280f, 300f)) {
            setContent {
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                }
            }
            runOnIdle { state.timelineZoom = 1000f }
            val before = DeskDrop.frameAt(Offset(400f, 100f))!!
            assertEquals(null, DeskDrop.frameAt(Offset(100f, 100f)))
            onRoot().performMouseInput { moveTo(Offset(400f, 100f)); scroll(5f) }
            assertTrue(onAllNodesWithContentDescription("Flipped").fetchSemanticsNodes().isEmpty())
            onRoot().performMouseInput { scroll(-5f) }
            onRoot().performMultiModalInput {
                mouse { moveTo(Offset(400f, 100f)) }
                key { keyDown(Key.ShiftLeft) }
                mouse { scroll(4f) }
                key { keyUp(Key.ShiftLeft) }
            }
            runOnIdle { assertTrue(DeskDrop.frameAt(Offset(400f, 100f))!! > before) }
            val zoom = state.timelineZoom
            onRoot().performMultiModalInput {
                key { keyDown(Key.MetaLeft) }
                mouse { scroll(1f) }
                key { keyUp(Key.MetaLeft) }
            }
            runOnIdle { assertTrue(state.timelineZoom != zoom) }
        }
        assertEquals(null, DeskDrop.frameAt(Offset(400f, 100f)))
        app.engine.close()
    }

    @Test fun middleButtonDragPans() {
        System.setProperty("am.data", File("build/timeline-grab-data").absolutePath)
        val app = DeskAppState()
        val id = app.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText()))
        val state = runBlocking { app.openNow(id)!! }
        runSkikoComposeUiTest(size = Size(1280f, 300f)) {
            setContent {
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                }
            }
            runOnIdle { state.timelineZoom = 1000f }
            val before = DeskDrop.frameAt(Offset(600f, 100f))!!
            onRoot().performMouseInput { moveTo(Offset(700f, 100f)); press(MouseButton.Tertiary); moveTo(Offset(400f, 100f)); release(MouseButton.Tertiary) }
            runOnIdle { assertTrue(DeskDrop.frameAt(Offset(600f, 100f))!! > before) }
            runOnIdle { assertEquals(0, state.frame) }
        }
        app.engine.close()
    }

    @Test fun sideButtonsSlideTheViewAndLeaveThePlayhead() {
        System.setProperty("am.data", File("build/timeline-side-data").absolutePath)
        val app = DeskAppState()
        val id = app.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText()))
        val state = runBlocking { app.openNow(id)!! }
        runSkikoComposeUiTest(size = Size(1280f, 300f)) {
            setContent {
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                }
            }
            runOnIdle { state.timelineZoom = 1000f }
            val start = DeskDrop.frameAt(Offset(600f, 100f))!!
            onRoot().performMouseInput { moveTo(Offset(700f, 100f)); press(MouseButton(4)); release(MouseButton(4)) }
            val later = runOnIdle { DeskDrop.frameAt(Offset(600f, 100f))!! }
            assertTrue(later > start)
            onRoot().performMouseInput { press(MouseButton(4)); release(MouseButton(4)) }
            runOnIdle { assertTrue(kotlin.math.abs(DeskDrop.frameAt(Offset(600f, 100f))!! - start - 2 * (later - start)) <= 1) }
            repeat(3) { onRoot().performMouseInput { press(MouseButton(3)); release(MouseButton(3)) } }
            runOnIdle { assertEquals(start, DeskDrop.frameAt(Offset(600f, 100f))!!) }
            runOnIdle { assertEquals(0, state.frame) }
            runOnIdle { assertTrue(DeskTimelineControls.slide != null) }
            onRoot().performMouseInput { moveTo(Offset(-10f, -10f)) }
            runOnIdle { assertEquals(null, DeskTimelineControls.slide) }
        }
        app.engine.close()
    }

    @Test fun keyframeMovesImmediately() {
        System.setProperty("am.data", File("build/timeline-keyframe-data").absolutePath)
        val app = DeskAppState()
        val xml = File("../testdata/scenes/styles.xml").readText().replace("t=\"1.000000\"", "t=\"0.500000\"")
        val source = Scene.parse(xml)
        val scene = Scene(source.node.copy(children = source.node.children.filter { it["id"] == "7006" }))
        val id = app.store.create(scene)
        val state = runBlocking { app.openNow(id)!! }
        val before = state.scene.layer(7006L)!!.keyframeTimes().maxOrNull()!!
        runSkikoComposeUiTest(size = Size(1280f, 300f)) {
            setContent {
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                }
            }
            runOnIdle { state.timelineZoom = 100f }
            onRoot().performMouseInput { moveTo(Offset(330f, 57f)); press(); moveTo(Offset(370f, 57f)); release() }
            runOnIdle { assertTrue(state.scene.layer(7006L)!!.keyframeTimes().maxOrNull()!! > before); state.undo(); assertEquals(before, state.scene.layer(7006L)!!.keyframeTimes().maxOrNull()) }
        }
        app.engine.close()
    }

    @Test fun keyframesOnClipEdgesCanBeGrabbed() {
        System.setProperty("am.data", File("build/timeline-edge-data").absolutePath)
        val app = DeskAppState()
        val source = Scene.parse(File("../testdata/scenes/styles.xml").readText())
        val scene = Scene(source.node.copy(children = source.node.children.filter { it["id"] == "7006" }))
        val id = app.store.create(scene)
        val state = runBlocking { app.openNow(id)!! }
        val keys = state.scene.layer(7006L)!!.keyframeTimes()
        val first = keys.minOrNull()!!
        val last = keys.maxOrNull()!!
        runSkikoComposeUiTest(size = Size(1280f, 300f)) {
            setContent {
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                }
            }
            runOnIdle { state.timelineZoom = 100f }
            waitForIdle()
            fun layer() = state.scene.layer(7006L)!!
            onRoot().performMouseInput { moveTo(Offset(186f, 57f)); press(); moveTo(Offset(216f, 57f)); release() }
            runOnIdle {
                assertTrue("first-frame keyframe moved ${layer().keyframeTimes()}", layer().keyframeTimes().minOrNull()!! > first)
                assertEquals(0, layer().startTime)
                state.undo()
                assertEquals(first, layer().keyframeTimes().minOrNull())
                state.clearForTest()
            }
            onRoot().performMouseInput { moveTo(Offset(181f, 57f)); press(); moveTo(Offset(211f, 57f)); release() }
            runOnIdle {
                assertTrue("start edge still trims", layer().startTime > 0)
                state.undo()
                state.clearForTest()
            }
            onRoot().performMouseInput { moveTo(Offset(475f, 57f)); press(); moveTo(Offset(445f, 57f)); release() }
            runOnIdle {
                assertTrue("last-frame keyframe moved ${layer().keyframeTimes()}", layer().keyframeTimes().maxOrNull()!! < last)
                assertEquals(2999, layer().endTime)
                state.undo()
                assertEquals(last, layer().keyframeTimes().maxOrNull())
                state.clearForTest()
            }
            onRoot().performMouseInput { moveTo(Offset(478f, 57f)); press(); moveTo(Offset(448f, 57f)); release() }
            runOnIdle {
                assertTrue("end edge still trims", layer().endTime < 2999)
                state.undo()
                state.clearForTest()
            }
        }
        app.engine.close()
    }

    private fun severalClips(dir: String, body: androidx.compose.ui.test.ComposeUiTest.(DeskAppState, app.absentmotion.editor.EditorState, Triple<Long, Long, Long>) -> Unit) {
        System.setProperty("am.data", File("build/$dir").absolutePath)
        val app = DeskAppState()
        val id = app.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText()))
        val state = runBlocking { app.openNow(id)!! }
        val rows = state.scene.layers.asReversed().map { it.id }
        val ids = Triple(rows[0], rows[1], rows[2])
        state.edit { s -> s.update(ids.second) { it.trimmedTo(500, 2499) }.update(ids.third) { it.trimmedTo(2000, 2999) } }
        runSkikoComposeUiTest(size = Size(1280f, 400f)) {
            setContent {
                val focus = remember { FocusRequester() }
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().background(Am.TimelineBg).focusRequester(focus).onKeyEvent { DeskKeys.handle(app, it) }.focusable()) { Timeline(state, Modifier.fillMaxSize()) }
                }
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
            runOnIdle { state.timelineZoom = 100f }
            waitForIdle()
            body(app, state, ids)
        }
        MultiSelect.clear()
        app.engine.close()
    }

    private fun androidx.compose.ui.test.ComposeUiTest.commandClick(at: List<Offset>) {
        for (point in at) onRoot().performMultiModalInput {
            key { keyDown(commandKey) }
            mouse { moveTo(point); press(); release() }
            key { keyUp(commandKey) }
        }
    }

    @Test fun severalSelectedClipsMoveTogether() = severalClips("timeline-multi-move") { _, state, (a, b, c) ->
        fun start(id: Long) = state.scene.layer(id)!!.startTime
        commandClick(listOf(Offset(300f, 57f), Offset(300f, 87f)))
        runOnIdle { assertEquals(setOf(a, b), MultiSelect.ids) }
        onRoot().performMouseInput { moveTo(Offset(300f, 57f)); press(); moveTo(Offset(330f, 57f)); moveTo(Offset(360f, 57f)); release() }
        runOnIdle {
            assertEquals(600, start(a))
            assertEquals(1100, start(b))
            assertEquals(2000, start(c))
            assertEquals(setOf(a, b), MultiSelect.ids)
            state.undo()
            assertEquals(0, start(a))
            assertEquals(500, start(b))
        }
        onRoot().performMouseInput { moveTo(Offset(300f, 87f)); press(); moveTo(Offset(330f, 87f)); moveTo(Offset(350f, 87f)); release() }
        runOnIdle {
            assertEquals(500, start(a))
            assertEquals(1000, start(b))
            state.undo()
            assertEquals(0, start(a))
            assertEquals(500, start(b))
        }
        onRoot().performMouseInput { moveTo(Offset(300f, 87f)); press(); moveTo(Offset(240f, 87f)); moveTo(Offset(100f, 87f)); release() }
        runOnIdle {
            assertEquals(0, start(a))
            assertEquals(500, start(b))
        }
    }

    @Test fun severalSelectedClipsStretchTogether() = severalClips("timeline-multi-stretch") { _, state, (a, b, c) ->
        fun clip(id: Long) = state.scene.layer(id)!!
        commandClick(listOf(Offset(300f, 57f), Offset(300f, 87f)))
        runOnIdle { assertEquals(setOf(a, b), MultiSelect.ids) }
        onRoot().performMouseInput { moveTo(Offset(480f, 57f)); press(); moveTo(Offset(450f, 57f)); moveTo(Offset(420f, 57f)); release() }
        runOnIdle {
            assertEquals(2399, clip(a).endTime)
            assertEquals(1899, clip(b).endTime)
            assertEquals(2999, clip(c).endTime)
            assertEquals(0, clip(a).startTime)
            assertEquals(500, clip(b).startTime)
            assertEquals(setOf(a, b), MultiSelect.ids)
            state.undo()
            assertEquals(2999, clip(a).endTime)
            assertEquals(2499, clip(b).endTime)
        }
        onRoot().performMouseInput { moveTo(Offset(430f, 87f)); press(); moveTo(Offset(460f, 87f)); moveTo(Offset(480f, 87f)); release() }
        runOnIdle {
            assertEquals(3499, clip(a).endTime)
            assertEquals(2999, clip(b).endTime)
            assertEquals(3499, state.scene.totalTime)
            state.undo()
            assertEquals(2999, clip(a).endTime)
            assertEquals(2499, clip(b).endTime)
            assertEquals(2999, state.scene.totalTime)
        }
        onRoot().performMouseInput { moveTo(Offset(182f, 57f)); press(); moveTo(Offset(212f, 57f)); moveTo(Offset(242f, 57f)); release() }
        runOnIdle {
            assertEquals(600, clip(a).startTime)
            assertEquals(1100, clip(b).startTime)
            assertEquals(2999, clip(a).endTime)
            state.undo()
            assertEquals(0, clip(a).startTime)
            assertEquals(500, clip(b).startTime)
        }
        onRoot().performMouseInput { moveTo(Offset(232f, 87f)); press(); moveTo(Offset(212f, 87f)); moveTo(Offset(202f, 87f)); release() }
        runOnIdle {
            assertEquals(0, clip(a).startTime)
            assertEquals(200, clip(b).startTime)
            state.undo()
            assertEquals(500, clip(b).startTime)
        }
        onRoot().performMouseInput { moveTo(Offset(480f, 57f)); press(); moveTo(Offset(300f, 57f)); moveTo(Offset(240f, 57f)); release() }
        runOnIdle {
            assertEquals(599, clip(a).endTime)
            assertTrue("b ${clip(b).endTime}", clip(b).endTime in 500..540)
            state.undo()
            assertEquals(2999, clip(a).endTime)
            assertEquals(2499, clip(b).endTime)
        }
        onRoot().performMouseInput { moveTo(Offset(300f, 57f)); press(); release(); moveTo(Offset(430f, 87f)); press(); moveTo(Offset(400f, 87f)); release() }
        runOnIdle {
            assertEquals(2999, clip(a).endTime)
            assertEquals(2199, clip(b).endTime)
            assertFalse(MultiSelect.active)
        }
    }

    @Test fun severalSelectedClipsSplitTogether() = severalClips("timeline-multi-split") { app, state, (a, b, c) ->
        runOnIdle { state.frame = 30 }
        val before = state.scene.layers.size
        commandClick(listOf(Offset(300f, 57f), Offset(300f, 87f), Offset(420f, 117f)))
        runOnIdle { assertEquals(setOf(a, b, c), MultiSelect.ids) }
        onRoot().performKeyInput { keyDown(commandKey); keyDown(Key.B); keyUp(Key.B); keyUp(commandKey) }
        runOnIdle {
            assertEquals(before + 2, state.scene.layers.size)
            assertEquals(999, state.scene.layer(a)!!.endTime)
            assertEquals(999, state.scene.layer(b)!!.endTime)
            assertEquals(2000, state.scene.layer(c)!!.startTime)
            assertEquals(2999, state.scene.layer(c)!!.endTime)
            assertFalse(MultiSelect.active)
            assertEquals(null, state.selectedId)
            state.undo()
            assertEquals(before, state.scene.layers.size)
            assertEquals(2999, state.scene.layer(a)!!.endTime)
            assertEquals(2499, state.scene.layer(b)!!.endTime)
        }
        commandClick(listOf(Offset(300f, 57f), Offset(300f, 87f)))
        onRoot().performMouseInput { moveTo(Offset(300f, 57f)); press(MouseButton.Secondary); release(MouseButton.Secondary) }
        onNodeWithText("Split at playhead").performClick()
        runOnIdle {
            assertEquals(before + 2, state.scene.layers.size)
            state.undo()
            assertEquals(before, state.scene.layers.size)
            MultiSelect.clear()
            state.selectedId = a
        }
        onRoot().performKeyInput { keyDown(commandKey); keyDown(Key.B); keyUp(Key.B); keyUp(commandKey) }
        runOnIdle {
            assertEquals(before + 1, state.scene.layers.size)
            assertEquals(2999, state.scene.layers.single { it.startTime == 1000 && it.endTime == 2999 }.endTime)
        }
    }

    @Test fun shiftClickWithoutAnchorFallsBackToOneLayer() {
        System.setProperty("am.data", File("build/timeline-anchor-data").absolutePath)
        val app = DeskAppState()
        val id = app.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText()))
        val state = runBlocking { app.openNow(id)!! }
        runSkikoComposeUiTest(size = Size(1280f, 500f)) {
            setContent {
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                }
            }
            waitForIdle()
            fun shiftClick(y: Float) = onRoot().performMultiModalInput {
                key { keyDown(Key.ShiftLeft) }
                mouse { moveTo(Offset(100f, y)); press(); release() }
                key { keyUp(Key.ShiftLeft) }
            }
            onRoot().performMouseInput { moveTo(Offset(100f, 57f)); press(); release() }
            runOnIdle { assertEquals(state.scene.layers.last().id, state.selectedId) }
            shiftClick(57f + 3 * 30f)
            runOnIdle { assertEquals(4, MultiSelect.ids.size); state.clearForTest() }
            onRoot().performMouseInput { moveTo(Offset(100f, 57f)); press(); release() }
            runOnIdle { state.deleteSelected(); assertEquals(null, state.selectedId) }
            val next = state.scene.layers.last().id
            shiftClick(57f)
            runOnIdle {
                assertEquals(next, state.selectedId)
                assertFalse(MultiSelect.active)
                state.clearForTest()
            }
        }
        MultiSelect.clear()
        app.engine.close()
    }

    @Test fun sizingScreenshots() {
        System.setProperty("am.data", File("build/timeline-sizing-data").absolutePath)
        val app = DeskAppState()
        val id = app.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText()))
        val state = runBlocking { app.openNow(id)!! }
        val sizes = listOf(1024 to 700, 1280 to 800, 1728 to 1080, 2560 to 1440)
        for (density in listOf(1f, 2f)) for ((width, height) in sizes) {
            runSkikoComposeUiTest(size = Size(width * density, height * density * 0.34f)) {
                setContent {
                    CompositionLocalProvider(LocalWide provides true, LocalDensity provides Density(density)) {
                        Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                    }
                }
                waitForIdle()
                val shots = File("build/ui-shots/timeline").also { it.mkdirs() }
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", shots.resolve("timeline-${width}x${height}-${density.toInt()}x.png"))
            }
        }
        app.engine.close()
    }

    @Test fun videoStripAppears() {
        System.setProperty("am.data", File("build/timeline-media-data").absolutePath)
        val app = DeskAppState()
        val repo = File("..").canonicalFile
        val xml = File("../testdata/scenes/media.xml").readText().replace("\"testdata/", "\"" + repo.resolve("testdata").toURI().toString().replaceFirst("file:/", "file:///") + "/")
        val id = app.store.create(Scene.parse(xml))
        val state = runBlocking { app.openNow(id)!! }
        runSkikoComposeUiTest(size = Size(1280f, 700f)) {
            setContent {
                CompositionLocalProvider(LocalWide provides true) {
                    Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) }
                }
            }
            Thread.sleep(12000)
            waitForIdle()
            val image = onRoot().captureToImage().toAwtImage()
            val shots = File("build/ui-shots/timeline").also { it.mkdirs() }
            ImageIO.write(image, "png", shots.resolve("timeline-video.png"))
            val colors = (240 until 800 step 3).map { image.getRGB(it, 117) }.toSet()
            assertTrue("video strip contains decoded pixels", colors.size > 20)
        }
        app.engine.close()
    }

    @Test fun namesOnAudioClipsCanBeHidden() {
        System.setProperty("am.data", File("build/timeline-names-data").absolutePath)
        val app = DeskAppState()
        val sound = File("../testdata/media").listFiles()!!.first { it.extension in setOf("m4a", "wav", "mp3", "ogg") }.canonicalFile
        val id = app.store.create(Scene.parse("""<?xml version="1.0" encoding="UTF-8"?>
<scene title="names" width="400" height="400" exportWidth="400" exportHeight="400" bgcolor="#ff000000" totalTime="4000" fps="30" amver="1043017" ffver="107">
<audio id="1" startTime="0" endTime="4000" label="SOUNDNAME" src="file://${sound.toURI().rawPath}" />
<shape id="2" startTime="0" endTime="4000" label="SHAPENAME" s=".rect" />
</scene>"""))
        val state = runBlocking { app.openNow(id)!! }
        val rows = state.scene.layers.reversed().map { it.kind }
        try {
            runSkikoComposeUiTest(size = Size(1280f, 300f)) {
                setContent { CompositionLocalProvider(LocalWide provides true) { Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) } } }
                fun shot(name: String): java.awt.image.BufferedImage {
                    waitForIdle()
                    Thread.sleep(2500)
                    waitForIdle()
                    return onRoot().captureToImage().toAwtImage().also { ImageIO.write(it, "png", File("build/ui-shots/timeline").also { d -> d.mkdirs() }.resolve("names-$name.png")) }
                }
                val on = shot("on")
                runOnIdle { app.settings.audioClipNames = false }
                val off = shot("off")
                val changed = (0 until on.height).filter { y -> (184 until 1270).any { x -> on.getRGB(x, y) != off.getRGB(x, y) } }
                assertTrue("rows $rows changed $changed", changed.isNotEmpty() && changed.last() - changed.first() < 28)
                runOnIdle { app.settings.audioClipNames = true }
                val back = shot("back")
                assertTrue((184 until 1270).all { x -> changed.all { y -> on.getRGB(x, y) == back.getRGB(x, y) } })
            }
        } finally {
            app.settings.audioClipNames = true
            app.engine.close()
        }
    }
}

private fun app.absentmotion.editor.EditorState.clearForTest() {
    selectedId = null
    MultiSelect.clear()
}
