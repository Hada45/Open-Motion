package app.absentmotion.tools.custom

import app.absentmotion.ai.modelConnection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ToolModelsTest {
    @get:Rule val temp = TemporaryFolder()
    private val signer = TestSigner()
    private val original = modelConnection
    private val resolver = ToolModels.resolve
    init { ToolModels.resolve = { listOf(java.net.InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))) } }
    private val param = "7767517\n1 1\nInput data 0 1 data\n".toByteArray()
    private val bin = ByteArray(300) { it.toByte() }

    @After fun restore() { modelConnection = original; ToolModels.resolve = resolver }

    private fun file(name: String, data: ByteArray, host: String = "models.example.com", sha: String = sha256Hex(data)) =
        """{"name": "$name", "url": "https://$host/m/$name", "bytes": ${data.size}, "sha256": "$sha"}"""

    private fun model(id: String = "m1", files: String = "${file("a.param", param)}, ${file("a.bin", bin)}", extra: String = "") =
        """{"id": "$id", "name": "Model $id", "licence": "MIT, someone", "files": [$files]$extra}"""

    private fun json(models: String = "[${model()}]", perms: String = "\"media\": true, \"ai\": true", min: Int = 81) =
        manifestJson(perms = perms, extra = """, "minVersion": $min, "models": $models""")

    private fun refused(text: String, block: () -> Unit) {
        try { block(); fail("expected a refusal: $text") } catch (_: ToolProblem) {}
    }

    private fun installed(): Pair<ToolStore, InstalledTool> {
        val store = ToolStore(temp.newFolder("tools"), 99, signer.keys)
        val review = readPackage(zipOf(signer.sign(toolFiles(json()))), 99, store.list(), store.seen(), "community:demo", signer.keys)
        return store to store.install(review)
    }

    private fun serve(vararg bodies: Pair<String, ByteArray>) {
        val map = bodies.toMap()
        modelConnection = { url ->
            val body = map.getValue(URL(url).path.substringAfterLast('/'))
            object : HttpURLConnection(URL(url)) {
                override fun connect() {}
                override fun usingProxy() = false
                override fun disconnect() {}
                override fun getResponseCode() = HTTP_OK
                override fun getInputStream(): InputStream = ByteArrayInputStream(body)
            }
        }
    }

    @Test fun goodModelsAreParsed() {
        val m = parseManifest(json(), 999).models.single()
        assertEquals("m1", m.id)
        assertEquals("models.example.com", m.host)
        assertEquals((param.size + bin.size).toLong(), m.bytes)
        assertEquals("a.param", m.param.name)
        assertEquals("a.bin", m.bin.name)
        assertEquals(0, m.scale)
        assertEquals(4, parseManifest(json("[${model(extra = ", \"scale\": 4")}]"), 999).models.single().scale)
        assertTrue(parseManifest(manifestJson(), 999).models.isEmpty())
    }

    @Test fun theExampleToolIsValid() {
        val files = exampleTool("photo-boost")
        val m = parseManifest(files.getValue("tool.json").decodeToString(), 999)
        assertEquals("raw.githubusercontent.com", m.models.single().host)
        assertEquals(setOf(Perm.Ai), m.perms)
        assertNotNull(ToolLogo.parse(files.getValue("logo.svg").decodeToString()))
    }

    @Test fun badModelsAreRefused() {
        val good = "${file("a.param", param)}, ${file("a.bin", bin)}"
        refused("no ai permission") { parseManifest(json(perms = "\"media\": true"), 999) }
        refused("ai without models") { parseManifest(manifestJson(perms = "\"media\": true, \"ai\": true", extra = ", \"minVersion\": 81"), 999) }
        refused("old version") { parseManifest(json(min = 80), 999) }
        refused("duplicate id") { parseManifest(json("[${model()}, ${model()}]"), 999) }
        val four = (1..4).joinToString { model("m$it") }
        refused("four models") { parseManifest(json("[$four]"), 999) }
        val plain = good.replace("https:", "http:")
        refused("http") { parseManifest(json("[${model(files = plain)}]"), 999) }
        refused("query") { parseManifest(json("[${model(files = good.replace("/a.bin\"", "/a.bin?x=1\""))}]"), 999) }
        refused("two hosts") { parseManifest(json("[${model(files = "${file("a.param", param)}, ${file("a.bin", bin, host = "other.example.com")}")}]"), 999) }
        refused("one file") { parseManifest(json("[${model(files = file("a.param", param))}]"), 999) }
        refused("two params") { parseManifest(json("[${model(files = "${file("a.param", param)}, ${file("b.param", param)}")}]"), 999) }
        refused("path in name") { parseManifest(json("[${model(files = "${file("../a.param", param)}, ${file("a.bin", bin)}")}]"), 999) }
        refused("short hash") { parseManifest(json("[${model(files = "${file("a.param", param, sha = "abc")}, ${file("a.bin", bin)}")}]"), 999) }
        refused("capital hash") { parseManifest(json("[${model(files = "${file("a.param", param, sha = "A".repeat(64))}, ${file("a.bin", bin)}")}]"), 999) }
        refused("odd scale") { parseManifest(json("[${model(extra = ", \"scale\": 3")}]"), 999) }
        refused("too big") { parseManifest(json("[${model(files = good.replace("\"bytes\": ${bin.size}", "\"bytes\": ${MAX_MODEL_BYTES + 1}"))}]"), 999) }
        refused("bad id") { parseManifest(json("[${model(id = "../x")}]"), 999) }
        for (id in listOf("con", "aux", "nul", "com1")) refused("$id is no folder on Windows") { parseManifest(json("[${model(id = id)}]"), 999) }
    }

    @Test fun downloadNeedsAgreementThenVerifiesAndRemovalGoesWithTheTool() = runBlocking {
        val (store, tool) = installed()
        val data = temp.newFolder("data")
        val m = tool.manifest.models.single()
        serve("a.param" to param, "a.bin" to bin)
        try { ToolModels.download(data, tool, m) {}; fail("needs agreement") } catch (e: ToolStop) { assertTrue(e.message!!.contains("Home > Tools")) }
        assertFalse(ToolModels.installed(data, tool, m))
        ToolModels.agree(data, tool, m)
        val steps = ArrayList<Float>()
        ToolModels.download(data, tool, m) { steps += it }
        assertTrue(ToolModels.installed(data, tool, m))
        assertEquals(1f, steps.last(), 0f)
        ToolModels.verify(data, tool, m)
        assertEquals(listOf("data"), parseGraph(param.decodeToString())!!.inputs)
        ToolModels.delete(data, tool, m)
        assertFalse(ToolModels.installed(data, tool, m))
        assertFalse(ToolModels.agreed(data, tool, m))
        ToolModels.agree(data, tool, m)
        ToolModels.download(data, tool, m) {}
        assertTrue(ToolModels.root(data, tool).isDirectory)
        assertEquals(File(data.parentFile, "models/tools").absolutePath, ToolModels.root(data, tool).parentFile.absolutePath)
        store.remove(tool, data)
        assertFalse(ToolModels.root(data, tool).exists())
    }

    @Test fun anUpdateDropsTheFilesOfModelsItNoLongerHas() = runBlocking {
        val (store, tool) = installed()
        val data = temp.newFolder("data")
        val m = tool.manifest.models.single()
        serve("a.param" to param, "a.bin" to bin)
        ToolModels.agree(data, tool, m)
        ToolModels.download(data, tool, m) {}
        ToolModels.prune(data, tool)
        assertTrue(ToolModels.installed(data, tool, m) && ToolModels.agreed(data, tool, m))
        val changed = json("[${model("m2")}]").replaceFirst("\"version\": 1", "\"version\": 2")
        val update = store.install(readPackage(zipOf(signer.sign(toolFiles(changed))), 99, store.list(), store.seen(), "community:demo", signer.keys))
        ToolModels.prune(data, update)
        assertEquals(emptyList<String>(), ToolModels.root(data, update).walk().drop(1).map { it.name }.toList())
    }

    @Test fun aWrongOrCutOffFileIsRefused() = runBlocking {
        val (_, tool) = installed()
        val data = temp.newFolder("data")
        val m = tool.manifest.models.single()
        ToolModels.agree(data, tool, m)
        for (bad in listOf(bin.copyOf(bin.size - 1), ByteArray(bin.size) { 7 })) {
            serve("a.param" to param, "a.bin" to bad)
            try { ToolModels.download(data, tool, m) {}; fail("bad file accepted") } catch (_: Exception) {}
            assertFalse(ToolModels.installed(data, tool, m))
            assertFalse(File(ToolModels.folder(data, tool, m), "a.bin").exists())
        }
        serve("a.param" to param, "a.bin" to bin)
        ToolModels.download(data, tool, m) {}
        File(ToolModels.folder(data, tool, m), "a.bin").writeBytes(ByteArray(bin.size) { 9 })
        assertTrue(ToolModels.installed(data, tool, m))
        try { ToolModels.verify(data, tool, m); fail("changed file accepted") } catch (_: ToolStop) {}
        assertFalse(ToolModels.installed(data, tool, m))
    }

    private fun hang(receiving: CompletableDeferred<Unit>, closed: CountDownLatch) {
        modelConnection = { url ->
            object : HttpURLConnection(URL(url)) {
                override fun connect() {}
                override fun usingProxy() = false
                override fun disconnect() = closed.countDown()
                override fun getResponseCode() = HTTP_OK
                override fun getInputStream() = object : InputStream() {
                    private var sent = false
                    override fun read() = throw java.io.IOException()
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (!sent) { sent = true; return 10 }
                        receiving.complete(Unit)
                        closed.await(60, TimeUnit.SECONDS)
                        throw java.io.IOException("closed")
                    }
                }
            }
        }
    }

    @Test fun cancellingTheDownloadStopsItAtOnce() = runBlocking {
        val (_, tool) = installed()
        val data = temp.newFolder("data")
        val m = tool.manifest.models.single()
        ToolModels.agree(data, tool, m)
        val closed = CountDownLatch(1)
        val receiving = CompletableDeferred<Unit>()
        hang(receiving, closed)
        val job = launch(Dispatchers.IO) { runCatching { ToolModels.download(data, tool, m) {} } }
        try {
            withTimeout(10_000) { receiving.await() }
            job.cancel()
            assertNotNull(kotlinx.coroutines.withTimeoutOrNull(3_000) { job.join() })
            assertFalse(ToolModels.installed(data, tool, m))
        } finally {
            closed.countDown()
        }
    }

    @Test fun aToolRemovedWhileItsModelDownloadsLeavesNothingBehind() = runBlocking {
        val (store, tool) = installed()
        val data = temp.newFolder("data")
        val m = tool.manifest.models.single()
        ToolModels.agree(data, tool, m)
        val closed = CountDownLatch(1)
        val receiving = CompletableDeferred<Unit>()
        hang(receiving, closed)
        val job = launch(Dispatchers.IO) { runCatching { ToolModels.download(data, tool, m) {} } }
        try {
            withTimeout(10_000) { receiving.await() }
            store.remove(tool, data)
        } finally {
            job.cancel()
            closed.countDown()
            job.join()
        }
        assertFalse(ToolModels.root(data, tool).exists())
    }

    @Test fun graphsAreReadFromParamFiles() {
        val two = "7767517\n3 3\nInput a 0 1 a\nInput b 0 1 b\nBinaryOp add 2 1 a b out 0=0\n"
        val g = parseGraph(two)!!
        assertEquals(listOf("a", "b"), g.inputs)
        assertEquals(listOf("out"), g.outputs)
        assertNull(parseGraph("7767518\n1 1\nInput a 0 1 a\n"))
        assertNull(parseGraph("7767517\n99999 1\nInput a 0 1 a\n"))
        assertNull(parseGraph("7767517\n2 2\nInput a 0 1 a\nConvolution c 1 1 a out 0=999999999999\n"))
        assertNull(parseGraph("7767517\n1 1\nConvolution c 0 1 out\n"))
        assertNull(parseGraph("7767517\n1 1\nInput a 0 1\n"))
        assertNull(parseGraph("not a param file"))
    }

    @Test fun paddingRepeatsTheEdgeAndCroppingGivesTheOriginalBack() {
        val t = app.absentmotion.ai.Tensor(floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f, 10f, 11f, 12f), 3, 2, 2)
        val p = aiPadded(t, 4)
        assertEquals(4, p.w)
        assertEquals(4, p.h)
        assertEquals(2, p.c)
        assertEquals(listOf(1f, 2f, 3f, 3f, 4f, 5f, 6f, 6f, 4f, 5f, 6f, 6f, 4f, 5f, 6f, 6f), p.data.take(16))
        assertEquals(t.data.toList(), aiCropped(p, 3, 2).data.toList())
        assertTrue(aiPadded(t, 1) === t)
    }

    @Test fun aHopelessSizeIsRefusedAndASensibleOneIsNot() {
        assertTrue(aiTooBig(2_200_000, 4L shl 30))
        assertFalse(aiTooBig(250_000, 4L shl 30))
        assertFalse(aiTooBig(4_000_000, 0))
        assertFalse(aiTooBig(2_200_000, 24L shl 30))
    }

    @Test fun twoFailedDownloadsRefuseUntilThePersonOpensTheToolAgain() {
        val (_, tool) = installed()
        val m = tool.manifest.models.single()
        assertFalse(ToolModels.refused(tool, m))
        ToolModels.failed(tool, m)
        assertFalse(ToolModels.refused(tool, m))
        ToolModels.failed(tool, m)
        assertTrue(ToolModels.refused(tool, m))
        ToolModels.opened(tool)
        assertFalse(ToolModels.refused(tool, m))
    }

    @Test fun anUpdateMarksNewButtonsTicksDownloadSizeAndChangedModels() {
        val perms = "\"ai\": true, \"network\": {\"hosts\": [\"api.example.com\"]}, \"download\": {\"maxMb\": %d}"
        val store = ToolStore(temp.newFolder("tools"), 99, signer.keys)
        fun review(version: Int, mb: Int, extra: String, bin: ByteArray) = readPackage(
            zipOf(signer.sign(toolFiles(manifestJson(version = version, perms = perms.format(mb), extra = """, "minVersion": 81, "models": [${model(files = "${file("a.param", param)}, ${file("a.bin", bin)}")}]$extra""")))),
            99, store.list(), store.seen(), "community:demo", signer.keys,
        )
        val first = review(1, 5, "", bin)
        assertEquals(emptySet<String>(), first.newParts)
        store.install(first)
        val same = review(2, 5, "", bin)
        assertEquals(emptySet<String>(), same.newParts)
        val next = review(2, 50, """, "buttons": [{"id": "go", "label": "Go"}], "badge": true""", ByteArray(300) { 7 })
        assertEquals(setOf("buttons", "running", "download", "model:m1"), next.newParts)
    }

    @Test fun newWeightsOfTheSameSizeAreNotTakenForTheOldOnes() = runBlocking {
        val (store, tool) = installed()
        val data = temp.newFolder("data")
        val m = tool.manifest.models.single()
        serve("a.param" to param, "a.bin" to bin)
        ToolModels.agree(data, tool, m)
        ToolModels.download(data, tool, m) {}
        fun update(version: Int, bin: ByteArray, host: String): InstalledTool {
            val text = json("[${model(files = "${file("a.param", param, host)}, ${file("a.bin", bin, host)}")}]").replaceFirst("\"version\": 1", "\"version\": $version")
            return store.install(readPackage(zipOf(signer.sign(toolFiles(text))), 99, store.list(), store.seen(), "community:demo", signer.keys)).also { ToolModels.prune(data, it) }
        }
        val moved = update(2, bin, "other.example.com")
        assertTrue(ToolModels.installed(data, moved, moved.manifest.models.single()))
        val trained = update(3, ByteArray(bin.size) { 5 }, "other.example.com")
        assertFalse(ToolModels.installed(data, trained, trained.manifest.models.single()))
    }

    @Test fun aModelThatIsThereNeedsNoInternetAndNoNewYes() = runBlocking {
        val (_, tool) = installed()
        val data = temp.newFolder("data")
        val m = tool.manifest.models.single()
        serve("a.param" to param, "a.bin" to bin)
        ToolModels.agree(data, tool, m)
        ToolModels.download(data, tool, m) {}
        ToolModels.resolve = { throw java.net.UnknownHostException(it) }
        ToolModels.root(data, tool).listFiles()!!.single { it.name.endsWith(".agreed") }.delete()
        ToolModels.download(data, tool, m) {}
        assertTrue(ToolModels.installed(data, tool, m))
    }

    @Test fun withoutInternetTheMessageDoesNotBlameTheNetworkOfTheHost() = runBlocking {
        val (_, tool) = installed()
        val data = temp.newFolder("data")
        val m = tool.manifest.models.single()
        ToolModels.agree(data, tool, m)
        ToolModels.resolve = { throw java.net.UnknownHostException(it) }
        val said = runCatching { ToolModels.download(data, tool, m) {} }.exceptionOrNull()
        assertFalse(said.toString(), said == null || "inside your network" in said.toString())
    }

    @Test fun twoDownloadsOfOneModelAtTheSameTimeBothWork() = runBlocking {
        val (_, tool) = installed()
        val data = temp.newFolder("data")
        val m = tool.manifest.models.single()
        ToolModels.agree(data, tool, m)
        modelConnection = { url ->
            val body = if (url.endsWith(".param")) param else bin
            object : HttpURLConnection(URL(url)) {
                private var from = 0
                override fun connect() {}
                override fun usingProxy() = false
                override fun disconnect() {}
                override fun setRequestProperty(key: String, value: String) { if (key == "Range") from = value.substringAfter('=').substringBefore('-').toInt() }
                override fun getResponseCode() = if (from > 0) HTTP_PARTIAL else HTTP_OK
                override fun getInputStream(): InputStream = object : ByteArrayInputStream(body, from, body.size - from) {
                    override fun read(b: ByteArray, off: Int, len: Int): Int { Thread.sleep(10); return super.read(b, off, minOf(len, 10)) }
                }
            }
        }
        val ends = List(2) { i -> async(Dispatchers.IO) { delay(i * 100L); runCatching { ToolModels.download(data, tool, m) {} }.exceptionOrNull() } }.awaitAll()
        assertEquals(listOf(null, null), ends)
        ToolModels.verify(data, tool, m)
    }
}
