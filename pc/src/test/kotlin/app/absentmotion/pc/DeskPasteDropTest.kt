package app.absentmotion.pc

import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runInternalSkikoComposeUiTest
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.desk.DeskKeys
import app.absentmotion.desk.DeskLibrary
import app.absentmotion.desk.DeskTransfer
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.copySelected
import app.absentmotion.model.Scene
import app.absentmotion.ui.editor.DeskDrop
import app.absentmotion.ui.editor.DeskPreviewBounds
import app.absentmotion.ui.editor.Incoming
import app.absentmotion.ui.editor.MaxLinkedMediaBytes
import app.absentmotion.ui.editor.fetchMedia
import app.absentmotion.ui.editor.mediaLinks
import app.absentmotion.ui.editor.receive
import app.absentmotion.ui.home.TrustedHttp
import app.absentmotion.ui.home.UpdateSource
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import java.io.File
import java.net.InetSocketAddress
import java.net.URI
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageTypeSpecifier
import javax.imageio.metadata.IIOMetadataNode

internal class PasteTransfer(private val flavors: Map<DataFlavor, Any>) : Transferable {
    override fun getTransferDataFlavors() = flavors.keys.toTypedArray()
    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor in flavors
    override fun getTransferData(flavor: DataFlavor): Any = flavors[flavor] ?: throw java.awt.datatransfer.UnsupportedFlavorException(flavor)
}

internal val HtmlFlavor = DataFlavor("text/html;class=java.lang.String")
internal val UriListFlavor = DataFlavor("text/uri-list;class=java.lang.String")

@OptIn(ExperimentalTestApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.ui.InternalComposeUiApi::class)
@Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")
internal fun ComposeUiTest.awtDrop(at: Offset, transfer: Transferable, hover: List<Offset> = listOf(at), between: () -> Unit = {}): Boolean {
    val root = (this as SkikoComposeUiTest).scene.rootDragAndDropNode
    var dropped = false
    runOnIdle {
        val first = DragAndDropEvent(DragAndDropTransferAction.Copy, transfer, hover.first())
        assertTrue(root.acceptDragAndDropTransfer(first))
        root.onEntered(first)
    }
    for (point in hover) {
        runOnIdle { root.onMoved(DragAndDropEvent(DragAndDropTransferAction.Copy, transfer, point)) }
        between()
    }
    runOnIdle {
        val event = DragAndDropEvent(DragAndDropTransferAction.Copy, transfer, at)
        try { dropped = root.onDrop(event) } finally { root.onEnded(event) }
    }
    return dropped
}

internal fun pngImage(color: Int, width: Int = 320, height: Int = 180): BufferedImage = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB).also { image ->
    for (x in 0 until width) for (y in 0 until height) image.setRGB(x, y, if ((x / 20 + y / 20) % 2 == 0) color else 0xffffffff.toInt())
}

internal fun animatedGif(file: File): File {
    file.parentFile.mkdirs()
    val writer = ImageIO.getImageWritersByFormatName("gif").next()
    ImageIO.createImageOutputStream(file).use { out ->
        writer.output = out
        writer.prepareWriteSequence(null)
        for (i in 0 until 6) {
            val image = BufferedImage(96, 64, BufferedImage.TYPE_INT_ARGB)
            for (x in 0 until 96) for (y in 0 until 64) image.setRGB(x, y, if ((x / 12 + y / 12 + i) % 2 == 0) 0xffff3300.toInt() else 0xff1d6bd6.toInt())
            val meta = writer.getDefaultImageMetadata(ImageTypeSpecifier.createFromRenderedImage(image), null)
            val format = meta.nativeMetadataFormatName
            val root = meta.getAsTree(format) as IIOMetadataNode
            (root.getElementsByTagName("GraphicControlExtension").item(0) as IIOMetadataNode).setAttribute("delayTime", "10")
            meta.setFromTree(format, root)
            writer.writeToSequence(IIOImage(image, null, meta), null)
        }
        writer.endWriteSequence()
    }
    return file
}

internal fun pngDataUri(image: BufferedImage): String {
    val bytes = java.io.ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
    return "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(bytes)
}


@OptIn(ExperimentalTestApi::class)
class DeskPasteDropTest {
    private val commandKey = if (System.getProperty("os.name").lowercase().contains("mac")) Key.MetaLeft else Key.CtrlLeft
    private val media = File("../testdata/media").canonicalFile

    private fun data(name: String) = System.setProperty("am.data", File("build/pastedrop-$name").also { it.deleteRecursively() }.absolutePath)

    private val system = DeskTransfer.board
    private val board = java.awt.datatransfer.Clipboard("test").also { b -> DeskTransfer.board = { b } }

    @org.junit.After fun systemClipboard() { DeskTransfer.board = system }

    private fun clip(transfer: Transferable) = board.setContents(transfer, null)

    private fun ComposeUiTest.desk(app: DeskAppState, scene: Scene) {
        setContent { Box(Modifier.onPreviewKeyEvent { DeskKeys.handle(app, it) }) { DeskApp(app) } }
        runBlocking { app.openNow(app.store.create(scene)) }
        waitUntil(timeoutMillis = 30_000) { app.engine.frame != null }
        mainClock.advanceTimeBy(1000)
    }

    private fun ComposeUiTest.paste() = onRoot().performKeyInput { keyDown(commandKey); pressKey(Key.V); keyUp(commandKey) }

    @OptIn(androidx.compose.ui.InternalComposeUiApi::class, androidx.compose.ui.test.InternalTestApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun onOneThread(block: suspend SkikoComposeUiTest.() -> Unit) =
        runInternalSkikoComposeUiTest(width = 1280, height = 800, coroutineDispatcher = kotlinx.coroutines.test.StandardTestDispatcher(), block = block)

    private fun ComposeUiTest.settle(done: () -> Boolean) {
        val end = System.currentTimeMillis() + 30_000
        while (!done()) { check(System.currentTimeMillis() < end) { "timed out" }; waitForIdle(); Thread.sleep(20) }
        waitForIdle()
    }

    private fun ComposeUiTest.added(state: EditorState, before: Int) {
        settle { state.scene.layers.size > before && !state.addingMedia }
        mainClock.advanceTimeBy(300)
    }

    private fun testHttp() = TrustedHttp(object : UpdateSource {
        override val releases = ""
        override val https = false
        override fun asset(tag: String, name: String) = ""
        override fun allows(url: URI, first: Boolean) = url.host == "127.0.0.1"
    })

    private fun server(): HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        val png = java.io.ByteArrayOutputStream().also { ImageIO.write(pngImage(0xff2fa36b.toInt()), "png", it) }.toByteArray()
        val gif = animatedGif(File("build/pastedrop-files/served.gif")).readBytes()
        fun serve(path: String, type: String, body: ByteArray, length: Long = body.size.toLong()) = createContext(path) { exchange ->
            exchange.responseHeaders.add("Content-Type", type)
            exchange.sendResponseHeaders(200, length)
            runCatching { exchange.responseBody.use { if (length == body.size.toLong()) it.write(body) } }
        }
        serve("/pictures/sunset.png", "image/png", png)
        serve("/loop.gif", "image/gif", gif)
        serve("/page", "text/html", "<html></html>".toByteArray())
        serve("/huge.mp4", "video/mp4", ByteArray(0), MaxLinkedMediaBytes + 1)
        createContext("/moved") { exchange -> exchange.responseHeaders.add("Location", "/loop.gif"); exchange.sendResponseHeaders(302, -1); exchange.close() }
        start()
    }

    @Test fun clipboardAndDropTextBecomeMediaLinks() {
        val links = mediaLinks(
            """<meta charset="utf-8"><a href="https://example.com/page"><img alt="x" src="https://cdn.example.com/a.gif?w=1&amp;h=2"></a><img src='http://plain.example.com/b.png'>""",
            "# comment\nhttps://example.com/c.jpg\nfile:///tmp/d.png",
            "https://example.com/e.mp4",
        )
        assertEquals(listOf("https://cdn.example.com/a.gif?w=1&h=2", "https://example.com/c.jpg", "https://example.com/e.mp4"), links)
        assertEquals(emptyList<String>(), mediaLinks(null, null, "just some words"))
        assertEquals(emptyList<String>(), mediaLinks(null, null, "https://user:pass@example.com/a.png"))
        assertEquals(1, mediaLinks("<img src=\"data:image/png;base64,iVBORw0K\">", null, null).size)
        val inbox = File("build/pastedrop-inbox").also { it.deleteRecursively() }
        val text = DeskTransfer.read(StringSelection("https://example.com/f.gif"), inbox)!!
        assertEquals(listOf("https://example.com/f.gif"), text.links)
        assertTrue(DeskTransfer.read(StringSelection("hello"), inbox)!!.empty)
        val browser = DeskTransfer.read(PasteTransfer(mapOf(HtmlFlavor to "<img src=\"https://example.com/g.webp\">", DataFlavor.imageFlavor to pngImage(0xffd6731d.toInt(), 40, 30))), inbox)!!
        assertEquals(listOf("https://example.com/g.webp"), browser.links)
        assertTrue(File(browser.picture!!.path!!).isFile)
    }

    @Test fun linkedMediaChecksTypeSizeAndRedirects() {
        val server = server()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val folder = File("build/pastedrop-downloads").also { it.deleteRecursively() }
            var progress = 0
            val png = fetchMedia("$base/pictures/sunset.png#top", folder, testHttp()) { progress = it }
            assertEquals("sunset.png", png.name)
            assertEquals(100, progress)
            assertEquals(320, ImageIO.read(png).width)
            assertEquals("loop.gif", fetchMedia("$base/moved", folder, testHttp()).name)
            assertEquals("sunset 2.png", fetchMedia("$base/pictures/sunset.png", folder, testHttp()).name)
            assertTrue(runCatching { fetchMedia("$base/page", folder, testHttp()) }.isFailure)
            assertTrue(runCatching { fetchMedia("$base/huge.mp4", folder, testHttp()) }.isFailure)
            assertTrue(runCatching { fetchMedia("https://example.com/a.png", folder, testHttp()) }.isFailure)
            assertEquals(3, folder.listFiles()!!.size)
            val data = fetchMedia(pngDataUri(pngImage(0xff1d6bd6.toInt(), 16, 8)), folder)
            assertEquals("png", data.extension)
            assertEquals(16, ImageIO.read(data).width)
        } finally { server.stop(0) }
    }

    @Test fun pasteImageGifVideoAndLink() {
        data("paste")
        val gif = animatedGif(File("build/pastedrop-files/dance.gif").absoluteFile)
        val server = server()
        try {
            onOneThread {
                val app = DeskAppState()
                desk(app, manyRows(3))
                val state = app.editor!!
                val context = android.content.Desk.context
                runOnIdle { state.frame = 12 }
                clip(PasteTransfer(mapOf(DataFlavor.imageFlavor to pngImage(0xff1d6bd6.toInt()))))
                var before = state.scene.layers.size
                paste()
                added(state, before)
                val picture = state.scene.layers.last()
                assertEquals(state.scene.frameStart(12), picture.startTime)
                val pictureUri = picture.mediaFill!!.uri
                assertTrue(pictureUri, state.store.inMediaFolder(pictureUri))
                assertTrue(DeskLibrary.files(setOf("png")).any { it.parentFile.name == "pasted" })
                clip(PasteTransfer(mapOf(DataFlavor.javaFileListFlavor to listOf(gif))))
                before = state.scene.layers.size
                paste()
                added(state, before)
                val moving = state.scene.layers.last()
                assertEquals("true", moving.node["loop"])
                assertTrue(moving.mediaFill!!.video)
                clip(PasteTransfer(mapOf(DataFlavor.javaFileListFlavor to listOf(media.resolve("test-video.mp4")))))
                before = state.scene.layers.size
                paste()
                added(state, before)
                assertTrue(state.scene.layers.last().mediaFill!!.video)
                assertTrue(DeskLibrary.files(setOf("mp4")).any { it.name == "test-video.mp4" })
                before = state.scene.layers.size
                runBlocking { state.receive(context, Incoming(links = listOf("http://127.0.0.1:${server.address.port}/loop.gif")), http = testHttp()) }
                assertEquals(before + 1, state.scene.layers.size)
                assertEquals("true", state.scene.layers.last().node["loop"])
                before = state.scene.layers.size
                clip(StringSelection("not a link"))
                paste()
                mainClock.advanceTimeBy(500)
                waitForIdle()
                assertTrue(state.scene.layers.size == before || state.scene.layers.size == before + 1)
                runBlocking { app.closeEditor() }
            }
        } finally { server.stop(0) }
    }

    @Test fun ownLayerCopyWinsUntilSomethingElseIsCopied() {
        data("order")
        onOneThread {
            val app = DeskAppState()
            desk(app, manyRows(2))
            val state = app.editor!!
            val source = state.scene.layers.first()
            clip(PasteTransfer(mapOf(DataFlavor.imageFlavor to pngImage(0xffd6731d.toInt()))))
            runOnIdle { state.selectedId = source.id; state.copySelected() }
            var before = state.scene.layers.size
            paste()
            added(state, before)
            assertEquals(source.label, state.scene.layers.last().label)
            assertEquals(null, state.scene.layers.last().mediaFill)
            clip(PasteTransfer(mapOf(DataFlavor.imageFlavor to pngImage(0xff2fa36b.toInt()))))
            before = state.scene.layers.size
            paste()
            added(state, before)
            assertTrue(state.scene.layers.last().mediaFill != null)
            runOnIdle { state.selectedId = source.id; state.copySelected() }
            before = state.scene.layers.size
            paste()
            added(state, before)
            assertEquals(source.label, state.scene.layers.last().label)
            runBlocking { app.closeEditor() }
        }
    }

    @Test fun dropsLandOnTheMediaPanelTheTimelineAndThePreview() {
        data("drop")
        onOneThread {
            val app = DeskAppState()
            desk(app, manyRows(3))
            val state = app.editor!!
            if (DeskDrop.library.isEmpty) onAllNodesWithText("Media", substring = false).filter(hasClickAction()).onFirst().performClick()
            mainClock.advanceTimeBy(300)
            val library = DeskDrop.library
            assertFalse(library.isEmpty)
            val pngs = DeskLibrary.files(setOf("png")).size
            var before = state.scene.layers.size
            val browser = PasteTransfer(mapOf(HtmlFlavor to "<img src=\"${pngDataUri(pngImage(0xffa33f9e.toInt(), 64, 64))}\">", DataFlavor.imageFlavor to pngImage(0xffa33f9e.toInt(), 64, 64)))
            assertTrue(awtDrop(library.center, browser) { runOnIdle { assertTrue(DeskDrop.outside && library.contains(DeskDrop.at)) } })
            settle { DeskLibrary.files(setOf("png")).size > pngs }
            runOnIdle { assertEquals(before, state.scene.layers.size); assertFalse(DeskDrop.outside) }
            val spot = (560..790 step 10).map { Offset(760f, it.toFloat()) }.first { DeskDrop.frameAt(it) != null }
            val wanted = (300..1200 step 5).map { Offset(it.toFloat(), spot.y) }.first { (DeskDrop.frameAt(it) ?: 0) >= 40 }
            val frame = DeskDrop.frameAt(wanted)!!
            before = state.scene.layers.size
            assertTrue(awtDrop(wanted, PasteTransfer(mapOf(DataFlavor.javaFileListFlavor to listOf(media.resolve("test-image.jpg"))))))
            added(state, before)
            assertEquals(state.scene.frameStart(frame), state.scene.layers.last().startTime)
            assertEquals(frame, state.frame)
            runOnIdle { state.frame = 7 }
            before = state.scene.layers.size
            assertTrue(awtDrop(DeskPreviewBounds.bounds.center, PasteTransfer(mapOf(UriListFlavor to "file:///nothing\n", DataFlavor.imageFlavor to pngImage(0xff2fa36b.toInt(), 50, 50)))))
            added(state, before)
            assertEquals(state.scene.frameStart(7), state.scene.layers.last().startTime)
            assertTrue(state.store.inMediaFolder(state.scene.layers.last().mediaFill!!.uri))
            runBlocking { app.closeEditor() }
        }
    }
}
