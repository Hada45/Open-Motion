package app.absentmotion.library

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import app.absentmotion.R
import app.absentmotion.i18n.AppText
import app.absentmotion.ui.home.ProjectLinkDialog
import app.absentmotion.ui.home.TrustedHttp
import app.absentmotion.ui.home.UpdateProblem
import app.absentmotion.ui.home.UpdateSource
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

class ProjectLinkTest {
    @get:Rule val temporary = TemporaryFolder()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val origin = URI("http://127.0.0.1:${server.address.port}")
    private val http = TrustedHttp(object : UpdateSource {
        override val https = false
        override val releases = ""
        override fun asset(tag: String, name: String) = ""
        override fun allows(url: URI, first: Boolean) = url.scheme == origin.scheme && url.authority == origin.authority
    })

    @After fun stop() = server.stop(0)

    @Test fun onlySecureFileLinksAndRecognizedAlightLinksAreAccepted() {
        assertNotNull(projectFileLink(" https://example.com/export?id=3 "))
        assertTrue(isAlightShare(projectFileLink("http://alight.link/public")!!))
        assertTrue(isAlightShare(projectFileLink("https://alight.page.link/public")!!))
        assertTrue(isAlightShare(projectFileLink("https://alightcreative.com/am/share/u/owner/p/project")!!))
        assertFalse(isAlightShare(projectFileLink("https://alight.link.example.com/project")!!))
        assertFalse(isAlightShare(projectFileLink("https://alightcreative.com/project.xml")!!))
        assertNull(projectFileLink("http://example.com/project.xml"))
        assertNull(projectFileLink("file:///sdcard/project.xml"))
        assertNull(projectFileLink("https://alight.link@example.com/project.xml"))
        assertNull(projectFileLink("https://example.com/project.xml#fragment"))
        assertThrows(UpdateProblem::class.java) { projectFileHttp(origin).get(origin.toString()) {} }
    }

    @Test fun pasteTakesOnlyAnAlightLinkFromCopiedText() {
        assertEquals("https://alight.link/SharedProject", alightLinkIn("look at this https://alight.link/SharedProject!"))
        assertEquals("alight.link/SharedProject", alightLinkIn("alight.link/SharedProject"))
        assertEquals(null, alightLinkIn("https://www.youtube.com/watch?v=abc"))
        assertEquals(null, alightLinkIn("https://example.com/project.xml"))
    }

    @Test fun pastedShareLinksIgnoreInvisibleBoundaryMarksAndHandleHttp() {
        val short = "https://alight.link/SharedProject"
        assertEquals(URI(short), projectFileLink("\u2060$short\u2060 \u200b"))
        assertEquals(URI(short), alightHttps(projectFileLink("http://alight.link/SharedProject\u2060")!!))
        assertEquals(URI(short), projectFileLink("alight.link/SharedProject"))
        assertFalse(alightPage(projectFileLink("https://alight.link/Share\u2060dProject")!!))
    }

    @Test fun incomingLinkIntentsAcceptOneUnambiguousAlightLink() {
        val short = "https://alight.link/SharedProject"
        assertEquals(URI(short), externalAlightLink("My project\nhttp://alight.link/SharedProject\u2060"))
        assertEquals(URI(short), externalAlightLink(short))
        assertNull(externalAlightLink("https://alight.link/A https://alight.link/B"))
        assertNull(externalAlightLink("https://alight.link.example.com/A"))
        assertNull(externalAlightLink("https://example.com/project.xml"))
    }

    @Test fun alightPreviewsReadMetadataWithoutFirebaseDownloads() {
        val fields = alightPreviewFields("""
            <META content='Cats &amp; Dogs &#x1F98B;' property='og:title'>
            <meta property="og:description" content="A project &quot;from Alight&quot;">
        """.trimIndent())
        assertEquals("Cats & Dogs 🦋", fields["og:title"])
        assertEquals("A project \"from Alight\"", fields["og:description"])
        val share = URI("https://alight.link/ShortId")
        val firebase = URI("https://firebasestorage.googleapis.com/v0/b/alight-creative.appspot.com/o/share%2Fu%2Fowner%2Fp%2Fproject%2Fprojectfiles.zip?alt=media")
        assertFalse(projectFileHop(share, firebase))
        assertTrue(projectFileHop(share, openMotionPackageUrl(share, official = true)))
        assertTrue(projectFileHop(share, openMotionPackageUrl(share, official = false)))
    }

    @Test fun alightSharesIdentifyOnlyCanonicalPathsAndRouteToResolver() {
        assertTrue(alightPage(URI("https://alight.link/ShortId")))
        assertTrue(alightPage(URI("https://alight.page.link/?link=https%3A%2F%2Falightcreative.com")))
        val canonical = URI("https://www.alightcreative.com/am/share/u/owner/p/project-123/?ref=share")
        assertTrue(isCanonicalAlightShare(canonical))
        assertEquals(
            "https://resolver.openmotionapp.my.id/api/am/official/package?url=https%3A%2F%2Fwww.alightcreative.com%2Fam%2Fshare%2Fu%2Fowner%2Fp%2Fproject-123%2F%3Fref%3Dshare",
            openMotionPackageUrl(canonical, official = true).toString(),
        )
        for (invalid in listOf(
            "https://alightcreative.com/am/share/u/owner/p/%2e%2e",
            "https://alightcreative.com/am/share/u/owner/p/project#fragment",
            "https://alightcreative.com/am/share/u/owner/p/project/asset",
            "https://alightcreative.com:8443/am/share/u/owner/p/project",
            "https://alightcreative.com.example.test/am/share/u/owner/p/project",
            "https://example@alightcreative.com/am/share/u/owner/p/project",
        )) assertFalse(isCanonicalAlightShare(URI(invalid)))
    }

    @Test fun linkedXmlIsImportedAndItsDownloadedCopyIsRemoved() {
        respond("/export.xml", "application/xml", scene("Linked XML"))
        server.createContext("/share") { request ->
            request.responseHeaders.set("Location", "/export.xml")
            request.sendResponseHeaders(302, -1)
            request.close()
        }
        server.start()
        val cache = temporary.newFolder("cache")
        val store = ProjectStore(temporary.newFolder("projects"))
        val report = runBlocking {
            withProjectLinkFile(origin.resolve("/share"), cache, http) { file ->
                Importer(store).import(file::inputStream).single()
            }
        }
        assertEquals("Linked XML", store.load(report.id)?.title)
        assertTrue(cache.listFiles().orEmpty().isEmpty())
    }

    @Test fun linkedAlightPackageUsesTheTemplateImportPath() {
        val bytes = ByteArrayOutputStream().also { data ->
            ZipOutputStream(data).use { zip ->
                for ((name, content) in listOf("project.xml" to scene("Linked Package"), "manifest.json" to """{"project":"project.xml"}""".toByteArray())) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(content)
                    zip.closeEntry()
                }
            }
        }.toByteArray()
        respond("/download", "application/octet-stream", bytes)
        server.start()
        val cache = temporary.newFolder("cache")
        val store = ProjectStore(temporary.newFolder("projects"))
        val report = runBlocking {
            withProjectLinkFile(origin.resolve("/download"), cache, http) { file ->
                Importer(store).import(file::inputStream).single()
            }
        }
        assertTrue(report.template)
        assertEquals("Linked Package", store.load(report.id)?.title)
        assertTrue(cache.listFiles().orEmpty().isEmpty())
    }

    @Test fun anInvalidAlightShareLinkFailsWithoutDownloading() {
        val error = assertThrows(ImportFailed::class.java) {
            runBlocking {
                withProjectLinkFile(URI("https://alight.link/invalid/share"), temporary.root, http) { error("Unexpected file") }
            }
        }
        assertEquals(R.string.project_link_alight, error.text.id)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun invalidAlightShareErrorAppearsInTheImportDialog() {
        runSkikoComposeUiTest(size = Size(720f, 520f)) {
            setContent { ProjectLinkDialog({}) { _, _ -> error("Unexpected file") } }
            onNode(hasSetTextAction()).performTextReplacement("https://alight.link/invalid/share")
            onNodeWithText(AppText.get(R.string.desk_import)).performClick()
            waitUntil(timeoutMillis = 5_000) {
                onAllNodesWithText(AppText.get(R.string.project_link_alight)).fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithText(AppText.get(R.string.project_link_alight)).assertIsDisplayed()
        }
    }

    @Test fun webPagesAndOversizedDownloadsNeverReachTheImporter() {
        respond("/web", "text/html; charset=utf-8", "<html>Share page</html>".toByteArray())
        server.createContext("/large") { request ->
            request.sendResponseHeaders(200, (256L shl 20) + 1)
            request.close()
        }
        server.start()
        val expected = listOf("/web" to R.string.project_link_web_page, "/large" to R.string.project_link_too_large)
        for ((path, message) in expected) {
            val error = assertThrows(ImportFailed::class.java) {
                runBlocking {
                    withProjectLinkFile(origin.resolve(path), temporary.root, http) { error("Unexpected file") }
                }
            }
            assertEquals(message, error.text.id)
        }
        assertTrue(temporary.root.listFiles().orEmpty().isEmpty())
    }

    @Test fun cancellingImportRemovesTheTemporaryDownload() {
        respond("/project", "text/xml", scene("Cancelled"))
        server.start()
        var download: File? = null
        assertThrows(CancellationException::class.java) {
            runBlocking {
                withProjectLinkFile(origin.resolve("/project"), temporary.root, http) {
                    download = it
                    throw CancellationException()
                }
            }
        }
        assertNotNull(download)
        assertFalse(download!!.exists())
    }

    @Test fun downloadProgressNeverGoesBackwardsWithKnownOrUnknownLength() {
        val payload = scene("Progress Test") + ByteArray(80 * 1024) { ' '.code.toByte() }
        respond("/known", "text/xml", payload)
        server.createContext("/chunked") { request ->
            request.responseHeaders.set("Content-Type", "text/xml")
            request.sendResponseHeaders(200, 0)
            request.responseBody.use { out ->
                out.write(payload, 0, payload.size / 2)
                out.flush()
                out.write(payload, payload.size / 2, payload.size - payload.size / 2)
            }
        }
        server.start()
        val seenKnown = mutableListOf<Pair<Long, Long>>()
        runBlocking {
            withProjectLinkFile(origin.resolve("/known"), temporary.root, http, onProgress = { done, total -> seenKnown += done to total }) {}
        }
        assertTrue(seenKnown.isNotEmpty())
        assertEquals(payload.size.toLong(), seenKnown.last().first)
        assertEquals(payload.size.toLong(), seenKnown.last().second)
        assertTrue(seenKnown.zipWithNext().all { (a, b) -> b.first >= a.first })

        val seenUnknown = mutableListOf<Pair<Long, Long>>()
        runBlocking {
            withProjectLinkFile(origin.resolve("/chunked"), temporary.root, http, onProgress = { done, total -> seenUnknown += done to total }) {}
        }
        assertTrue(seenUnknown.isNotEmpty())
        assertEquals(payload.size.toLong(), seenUnknown.last().first)
        assertEquals(payload.size.toLong(), seenUnknown.last().second)
        assertTrue(seenUnknown.zipWithNext().all { (a, b) -> b.first >= a.first })
    }

    @Suppress("DEPRECATION")
    @OptIn(ExperimentalTestApi::class)
    @Test fun clipboardIconPastesAndProgressDialogCompletesWithOpenAndClose() {
        val bytes = String(scene("Summer Edit")).replace("/>", """><text id="77" startTime="0" endTime="900" font="imported?name=Spookyy.otf" size="40"><content>Boo</content></text></scene>""").toByteArray()
        respond("/summer.xml", "application/xml", bytes)
        server.start()
        val store = ProjectStore(temporary.newFolder("projects"))
        var openedId: String? = null
        var dismissed = false
        val linkUrl = origin.resolve("/summer.xml").toString()
        val linkHttp = TrustedHttp(object : UpdateSource {
            override val https = false
            override val releases = ""
            override fun asset(tag: String, name: String) = ""
            override fun allows(url: URI, first: Boolean) = url.scheme == origin.scheme && url.authority == origin.authority
        })
        val fakeClipboard = object : ClipboardManager {
            private var held: AnnotatedString? = AnnotatedString(linkUrl)
            override fun getText(): AnnotatedString? = held
            override fun setText(annotatedString: AnnotatedString) { held = annotatedString }
        }
        runSkikoComposeUiTest(size = Size(720f, 520f)) {
            setContent {
                CompositionLocalProvider(LocalClipboardManager provides fakeClipboard) {
                    ProjectLinkDialog(
                        onDismiss = { dismissed = true },
                        onOpen = { id, _ -> openedId = id },
                        httpFor = { linkHttp },
                        parseLink = { text -> runCatching { URI(text) }.getOrNull()?.takeIf { it.authority == origin.authority } ?: projectFileLink(text) },
                    ) { uri, _ ->
                        val reporter = coroutineContext[LinkProgressReporter]
                        delay(80)
                        val report = Importer(store, hasFont = { false }).import(onProgress = { f ->
                            reporter?.report(LinkImportUpdate(fraction = f * 0.9f))
                        }) { File(uri.path!!).inputStream() }.single()
                        reporter?.report(LinkImportUpdate(fraction = 0.98f, title = report.title, report = report))
                        report.id
                    }
                }
            }
            onNodeWithContentDescription(AppText.get(R.string.project_link_paste)).performClick()
            assertTrue(onAllNodesWithText(linkUrl).fetchSemanticsNodes().isEmpty())
            onNode(hasSetTextAction()).performTextReplacement(linkUrl)
            onNodeWithText(linkUrl).assertIsDisplayed()
            onNodeWithText(AppText.get(R.string.desk_import)).performClick()
            waitUntil(timeoutMillis = 5_000) {
                onAllNodesWithText(AppText.get(R.string.project_link_imported, "Summer Edit")).fetchSemanticsNodes().isNotEmpty()
            }
            onNodeWithText(AppText.get(R.string.project_link_imported, "Summer Edit")).assertIsDisplayed()
            onNodeWithText(AppText.get(R.string.library_report_fonts)).assertIsDisplayed()
            onNodeWithText("Spookyy", substring = true).assertIsDisplayed()
            onNodeWithText(AppText.get(R.string.action_close)).assertIsDisplayed()
            onNodeWithText(AppText.get(R.string.open)).performClick()
            assertTrue(dismissed)
            assertEquals("Summer Edit", store.load(openedId!!)?.title)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun cancelStopsDownloadAndTryAgainReturnsToInputOnFailure() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.createContext("/slow.xml") { request ->
            request.responseHeaders.set("Content-Type", "application/xml")
            request.sendResponseHeaders(200, 1024L)
            request.responseBody.write(scene("Slow"))
            request.responseBody.flush()
            started.countDown()
            runCatching { release.await(5, TimeUnit.SECONDS) }
            runCatching { request.close() }
        }
        server.start()
        val linkHttp = TrustedHttp(object : UpdateSource {
            override val https = false
            override val releases = ""
            override fun asset(tag: String, name: String) = ""
            override fun allows(url: URI, first: Boolean) = url.scheme == origin.scheme && url.authority == origin.authority
        })
        var dismissed = false
        try {
            runSkikoComposeUiTest(size = Size(720f, 520f)) {
                setContent {
                    ProjectLinkDialog(
                        onDismiss = { dismissed = true },
                        httpFor = { linkHttp },
                        parseLink = { text -> runCatching { URI(text) }.getOrNull()?.takeIf { it.authority == origin.authority } ?: projectFileLink(text) },
                    ) { _, _ -> null }
                }
                onNode(hasSetTextAction()).performTextReplacement(origin.resolve("/slow.xml").toString())
                onNodeWithText(AppText.get(R.string.desk_import)).performClick()
                assertTrue(started.await(5, TimeUnit.SECONDS))
                onNodeWithText(AppText.get(R.string.cancel)).assertIsDisplayed()
                onNodeWithText(AppText.get(R.string.cancel)).performClick()
                assertTrue(dismissed)
            }

            runSkikoComposeUiTest(size = Size(720f, 520f)) {
                setContent { ProjectLinkDialog({}) { _, _ -> error("Unexpected file") } }
                onNode(hasSetTextAction()).performTextReplacement("https://alight.link/invalid/share")
                onNodeWithText(AppText.get(R.string.desk_import)).performClick()
                waitUntil(timeoutMillis = 5_000) {
                    onAllNodesWithText(AppText.get(R.string.community_try_again)).fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText(AppText.get(R.string.action_close)).assertIsDisplayed()
                onNodeWithText(AppText.get(R.string.community_try_again)).performClick()
                waitUntil(timeoutMillis = 5_000) {
                    onAllNodesWithText(AppText.get(R.string.desk_import)).fetchSemanticsNodes().isNotEmpty()
                }
                onNodeWithText("https://alight.link/invalid/share").assertIsDisplayed()
            }
        } finally {
            release.countDown()
        }
    }

    @Test fun trustedHttpSendsOriginAndRefererHeadersToResolver() {
        var receivedOrigin: String? = null
        var receivedReferer: String? = null
        server.createContext("/headers-check") { exchange ->
            receivedOrigin = exchange.requestHeaders.getFirst("Origin")
            receivedReferer = exchange.requestHeaders.getFirst("Referer")
            val body = "ok".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        val source = UpdateSource("http://127.0.0.1:${server.address.port}", https = false)
        val headers = mapOf("Origin" to OpenMotionResolverOrigin, "Referer" to "$OpenMotionResolverOrigin/")
        val body = TrustedHttp(source).get(origin.resolve("/headers-check").toString(), headers) { conn ->
            conn.inputStream.bufferedReader().readText()
        }
        assertEquals("ok", body)
        assertEquals(OpenMotionResolverOrigin, receivedOrigin)
        assertEquals("$OpenMotionResolverOrigin/", receivedReferer)
    }

    private fun respond(path: String, mime: String, bytes: ByteArray) = server.createContext(path) { request ->
        request.responseHeaders.set("Content-Type", mime)
        request.sendResponseHeaders(200, bytes.size.toLong())
        request.responseBody.use { it.write(bytes) }
    }

    private fun scene(title: String) = """<scene title="$title" width="160" height="160" fps="30" totalTime="1000"/>""".toByteArray()
}
