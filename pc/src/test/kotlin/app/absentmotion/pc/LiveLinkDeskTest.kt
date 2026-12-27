package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.EditorState
import app.absentmotion.library.LiveEndReason
import app.absentmotion.library.LiveHolder
import app.absentmotion.library.LiveHostLink
import app.absentmotion.library.LiveLinkDevice
import app.absentmotion.library.LivePairCode
import app.absentmotion.library.LiveSession
import app.absentmotion.library.LiveSessionHost
import app.absentmotion.library.LiveSessionState
import app.absentmotion.library.PairedDevice
import app.absentmotion.library.liveConnectPair
import app.absentmotion.library.liveConnectSaved
import app.absentmotion.model.Scene
import app.absentmotion.ui.editor.LiveLinkHost
import app.absentmotion.ui.editor.LiveLinkPhone
import app.absentmotion.ui.home.DeviceSend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class LiveLinkDeskTest {
    private val shots = File("build/ui-shots/live-link").also { it.mkdirs() }

    private fun scene(label: String) =
        Scene.parse(
            """<scene title="Live" width="640" height="480" fps="30" totalTime="2000" bgcolor="#ff000000">""" +
                """<shape id="1" label="$label" startTime="0" endTime="2000" s=".rect"><transform><location value="100.0,200.0,0.0"/></transform></shape></scene>""",
        )

    private class PhoneHost(first: Scene) : LiveSessionHost {
        val current = AtomicReference(first)
        val applied = java.util.concurrent.CopyOnWriteArrayList<Scene>()
        override fun currentScene() = current.get()
        override fun openMedia(uri: String): InputStream? = null
        override fun applyRemoteScene(scene: Scene, gestureKey: Long, commit: Boolean, revision: Long) { current.set(scene); applied += scene }
        override fun onState(state: LiveSessionState) {}
        override fun onEnded(reason: LiveEndReason) {}
    }

    @Test fun phoneEditsReachTheComputerEditorAsOneUndoAndControlCanBeTakenBack() {
        System.setProperty("am.data", File("build/live-link-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        runSkikoComposeUiTest(size = Size(1600f, 1000f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val state = runBlocking { app.openNow(app.store.create(scene("Original")))!! }
            waitUntil(timeoutMillis = 30_000) { app.engine.frame != null }
            runOnIdle { LiveLinkHost.open(state.settings) }
            waitUntil(timeoutMillis = 15_000) { LiveLinkHost.link != null }
            if (onAllNodesWithText("Continue").fetchSemanticsNodes().isNotEmpty()) onNodeWithText("Continue").performClick()
            waitUntil(timeoutMillis = 15_000) { LiveLinkHost.link?.code != null }
            onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage().also { ImageIO.write(it, "png", shots.resolve("01-code.png")) }
            val code = LiveLinkHost.link!!.code!!

            val phoneHost = PhoneHost(scene("Original"))
            val connected = CompletableFuture.supplyAsync {
                runBlocking {
                    val auth = liveConnectPair(listOf("127.0.0.1"), code.port, code.key, "phone-1", "Test Phone")
                    LiveSession(auth.channel, false, "phone-1", "Test Phone", auth.device.id, auth.device.name, "", "", File("build/live-link-phone-media").also { it.mkdirs() }, phoneHost).also { it.start() }
                }
            }
            waitUntil(timeoutMillis = 30_000) { connected.isDone && phoneHost.applied.isNotEmpty() && state.liveLock != null }
            val phone = connected.get()
            waitUntil(timeoutMillis = 15_000) { !LiveLinkHost.dialog }
            onNodeWithText("Test Phone is editing").assertExists()
            onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage().also { ImageIO.write(it, "png", shots.resolve("02-locked.png")) }

            runOnIdle { state.edit { it.withTitle("Refused") } }
            assertEquals("Live", state.project.title)

            CompletableFuture.runAsync { runBlocking { phone.sendEditNow(scene("FromPhone")) } }
            waitUntil(timeoutMillis = 15_000) { state.project.layer(1L)?.label == "FromPhone" && state.canUndo }

            onNodeWithText("Take back control").performClick()
            waitUntil(timeoutMillis = 15_000) { state.liveLock == null && state.liveActive != null }
            onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage().also { ImageIO.write(it, "png", shots.resolve("03-taken-back.png")) }
            waitUntil(timeoutMillis = 15_000) { !phone.holdsControl() }
            runOnIdle { state.undo() }
            assertEquals("Original", state.project.layer(1L)?.label)
            assertFalse(state.canUndo)
            waitUntil(timeoutMillis = 15_000) { phoneHost.current.get().layer(1L)?.label == "Original" }
            assertEquals(LiveHolder.Computer, phone.holder)

            phone.leave()
            waitUntil(timeoutMillis = 15_000) { state.liveActive == null && state.liveLock == null }
            assertNotNull(app.editor)
            runBlocking { app.closeEditor() }
        }
    }

    private inner class Desk(folder: String) {
        private val ui = TestCoroutineScheduler()
        private val media = File("build/live-link-phone-media").also { it.mkdirs() }
        private val app = System.setProperty("am.data", File("build/$folder").also { it.deleteRecursively(); it.mkdirs() }.absolutePath).let { DeskAppState() }
        val state = runBlocking { app.openNow(app.store.create(scene("Original")))!! }
        val link = LiveHostLink(app.context, state, state.settings, "Test Mac", null, CoroutineScope(StandardTestDispatcher(ui))).also { it.start() }
        val phone = PhoneHost(scene("Original"))
        private val device: PairedDevice
        val first: LiveSession

        init {
            val codes = CoroutineScope(Dispatchers.IO).launch { link.showCodes() }
            until { link.code != null }
            val code = link.code!!
            val auth = runBlocking { liveConnectPair(listOf("127.0.0.1"), code.port, code.key, "phone-1", "Test Phone") }
            codes.cancel()
            device = auth.device
            first = LiveSession(auth.channel, false, "phone-1", "Test Phone", device.id, device.name, "", "", media, phone).also { it.start() }
            until { phone.applied.isNotEmpty() && state.liveLock?.reconnecting == false }
        }

        fun label() = state.project.layer(1L)?.label

        fun back(from: LiveSession) = LiveSession(
            runBlocking { liveConnectSaved(device, "phone-1") }, false, "phone-1", "Test Phone", device.id, device.name, from.projectId, "", media, phone,
            initialHolder = from.holder, initialControlSeq = from.controlSeq, initialRevision = from.currentRevision, resumed = true,
        ).also { it.start() }

        fun until(condition: () -> Boolean) {
            val end = System.nanoTime() + 15_000_000_000
            while (!condition()) {
                if (System.nanoTime() > end) throw AssertionError("Timed out: ${label()}, ${state.liveLock}, ${state.liveActive}")
                ui.runCurrent()
                Thread.sleep(5)
            }
        }

        fun later(ms: Long) {
            ui.advanceTimeBy(ms)
            ui.runCurrent()
        }

        fun close() {
            link.stop()
            runBlocking { app.closeEditor() }
        }
    }

    @Test fun aLostPhoneThatComesBackLateGetsWhatTheComputerDidMeanwhile() = with(Desk("live-link-late-data")) {
        first.drop()
        until { state.liveLock?.reconnecting == true }
        later(31_000)
        assertNull(state.liveLock)
        phone.current.set(scene("Not sent yet"))
        val second = back(first)
        until { label() == "Not sent yet" && state.liveLock?.reconnecting == false }

        second.drop()
        until { state.liveLock?.reconnecting == true }
        state.liveLock!!.onTakeControl()
        assertNull(state.liveLock)
        state.edit { scene("Computer") }
        val third = back(second)
        until { label() != "Computer" || phone.current.get().layer(1L)?.label == "Computer" }
        assertEquals("Computer", label())
        until { state.liveActive != null }
        assertEquals(LiveHolder.Computer, third.holder)

        third.drop()
        until { state.liveActive == null }
        assertNull(state.liveLock)
        state.edit { scene("Still working") }
        assertEquals("Still working", label())
        val fourth = back(third)
        until { phone.current.get().layer(1L)?.label == "Still working" && state.liveActive != null }

        fourth.leave()
        until { state.liveActive == null && state.liveLock == null }
        close()
    }

    @Test fun aPhoneThatIsBackBeforeTheComputerShowedTheLossGoesOnEditing() = with(Desk("live-link-race-data")) {
        val lost = link.bridge.session!!
        first.drop()
        while (!lost.isClosed) Thread.sleep(5)
        phone.current.set(scene("Not sent yet"))
        val second = back(first)
        while (link.bridge.session === lost || link.bridge.session?.mediaReady != true) Thread.sleep(5)
        until { label() == "Not sent yet" && state.liveLock?.reconnecting == false }
        later(40_000)
        assertNotNull(state.liveLock)
        assertTrue(second.holdsControl())
        close()
    }

    @Test fun phoneSideStoresTheComputerProjectInItsOwnFolderAndItsEditsReachTheComputer() {
        System.setProperty("am.data", File("build/live-link-phone-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        runSkikoComposeUiTest(size = Size(1600f, 1000f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val state = runBlocking { app.openNow(app.store.create(scene("Original")))!! }
            waitUntil(timeoutMillis = 30_000) { app.engine.frame != null }
            runOnIdle { LiveLinkHost.open(state.settings) }
            waitUntil(timeoutMillis = 15_000) { LiveLinkHost.link != null }
            if (onAllNodesWithText("Continue").fetchSemanticsNodes().isNotEmpty()) onNodeWithText("Continue").performClick()
            waitUntil(timeoutMillis = 15_000) { LiveLinkHost.link?.code != null }
            val code = LiveLinkHost.link!!.code!!
            val local = LivePairCode(listOf("127.0.0.1"), code.port, code.name, code.serverId, code.key, ByteArray(0), code.expires)
            runOnIdle { DeviceSend.opener = null; LiveLinkPhone.scan() }
            assertTrue(LiveLinkPhone.connectScanned(app.context, local.qrText()))
            waitUntil(timeoutMillis = 30_000) { LiveLinkPhone.pending != null }
            val run = LiveLinkPhone.pending!!
            val copy = app.store.load(run.projectId)
            assertEquals("Original", copy?.layer(1L)?.label)
            waitUntil(timeoutMillis = 15_000) { state.liveLock != null }
            val phone = EditorState(run.projectId, copy!!, state.store, state.engine, state.settings, state.saver)
            runOnIdle { run.attach(phone) }
            waitUntil(timeoutMillis = 5_000) { phone.liveActive != null }
            runBlocking { run.bridge.session!!.sendEditNow(scene("PhoneSide")) }
            waitUntil(timeoutMillis = 15_000) { state.project.layer(1L)?.label == "PhoneSide" }
            run.stop()
            waitUntil(timeoutMillis = 15_000) { state.liveLock == null }
            assertTrue(LiveLinkDevice.peers(app.context).list().any { it.name == run.bridge.session?.peerName || it.computer })
            runBlocking { app.closeEditor() }
        }
    }
}
