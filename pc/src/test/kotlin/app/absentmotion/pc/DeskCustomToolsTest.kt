package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.R
import app.absentmotion.audio.audioEffects
import app.absentmotion.audio.gain
import app.absentmotion.model.effectProperty
import app.absentmotion.model.effects
import app.absentmotion.tools.custom.ToolEnd
import app.absentmotion.tools.custom.ToolProblem
import app.absentmotion.tools.custom.ToolStore
import app.absentmotion.tools.custom.readPackage
import app.absentmotion.tools.custom.runTool
import app.absentmotion.ui.editor.toolProject
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DeskCustomToolsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val context by lazy {
        val root = tmp.newFolder("data")
        object : android.content.Context() {
            override val filesDir = File(root, "files").apply { mkdirs() }
            override val cacheDir = File(root, "cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = File(root, "external").apply { mkdirs() }
        }
    }
    private val store by lazy { ToolStore(File(context.filesDir, "tools"), 999, keys) }

    private val pair = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val keys = listOf(app.absentmotion.tools.custom.TrustKey("unit", java.util.Base64.getEncoder().encodeToString(pair.public.encoded)))

    private fun signed(files: Map<String, ByteArray>): Map<String, ByteArray> {
        val sig = java.security.Signature.getInstance("Ed25519").run { initSign(pair.private); update(app.absentmotion.tools.custom.signedMessage(files)); sign() }
        return files + ("signature.json" to """{"key": "unit", "signature": "${java.util.Base64.getEncoder().encodeToString(sig)}"}""".toByteArray())
    }

    private fun zip(files: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> files.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }.toByteArray()

    private val logo = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="currentColor"><path d="M4 4L20 20"/></svg>"""

    private fun installFiles(files: Map<String, ByteArray>): app.absentmotion.tools.custom.InstalledTool =
        store.install(readPackage(zip(signed(files)), 999, store.list(), store.seen(), "file", keys))

    private fun install(source: String, perms: String = "\"media\": true", id: String = "demo"): app.absentmotion.tools.custom.InstalledTool {
        val manifest = """{"id": "$id", "name": "Demo", "version": 1, "api": 2, "logo": "logo.svg", "creator": "Someone", "where": ["home"], "permissions": {$perms}, "inputs": []}"""
        return installFiles(mapOf("tool.json" to manifest.toByteArray(), "main.js" to source.toByteArray(), "logo.svg" to logo.toByteArray()))
    }

    private fun example(name: String) = installFiles(File("../testdata/tools/$name").listFiles()!!.filter { it.isFile }.associate { it.name to it.readBytes() })

    private fun run(tool: app.absentmotion.tools.custom.InstalledTool, values: Map<String, Any?> = emptyMap()) = runBlocking {
        runTool(context, tool, store, values, null, {}, {})
    }

    private class FakeProject(val layers: List<Map<String, Any?>>) : app.absentmotion.tools.custom.ToolProject {
        val keys = ArrayList<app.absentmotion.tools.custom.KeyChange>()
        var commits = 0
        override fun info(): Map<String, Any?> = mapOf("id" to "p1", "name" to "Test", "width" to 1920, "height" to 1080, "fps" to 30, "durationMs" to 10_000, "timeMs" to 1000)
        override fun layers(groups: Boolean) = layers
        override suspend fun commit(adds: List<Pair<File, Long>>, keys: List<app.absentmotion.tools.custom.KeyChange>, changes: List<app.absentmotion.tools.custom.LayerChange>) { commits++; this.keys += keys }
    }

    private fun event(project: FakeProject?, settings: org.json.JSONObject, extra: Map<String, Any> = emptyMap()) = org.json.JSONObject().apply {
        put("project", org.json.JSONObject(project?.info() ?: mapOf("id" to "p1", "name" to "Test")))
        if (project != null) {
            put("layers", org.json.JSONArray(project.layers.map { org.json.JSONObject(it) }))
            put("selected", org.json.JSONArray(listOf(project.layers.first()["id"])))
        }
        put("settings", settings)
        extra.forEach { (k, v) -> put(k, v) }
    }

    private fun settingsOf(tool: app.absentmotion.tools.custom.InstalledTool) = org.json.JSONObject(app.absentmotion.tools.custom.ToolSettings.values(context, tool))

    private fun sha(bytes: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun modelTool(id: String, param: ByteArray, bin: ByteArray, source: String, inputs: String = "[]", perms: String = "\"ai\": true"): app.absentmotion.tools.custom.InstalledTool {
        fun f(name: String, data: ByteArray) = """{"name": "$name", "url": "https://models.example.com/$name", "bytes": ${data.size}, "sha256": "${sha(data)}"}"""
        val manifest = """{"id": "$id", "name": "Net", "version": 1, "api": 2, "minVersion": 81, "logo": "logo.svg", "creator": "Someone", "where": ["home"], "permissions": {$perms}, "inputs": $inputs,
            "models": [{"id": "net", "name": "Tiny", "licence": "MIT", "files": [${f("n.param", param)}, ${f("n.bin", bin)}]}]}"""
        val tool = installFiles(mapOf("tool.json" to manifest.toByteArray(), "main.js" to source.toByteArray(), "logo.svg" to logo.toByteArray()))
        val folder = File(File(context.filesDir, "models/tools"), tool.key + "/net").apply { mkdirs() }
        File(folder, "n.param").writeBytes(param)
        File(folder, "n.bin").writeBytes(bin)
        return tool
    }

    @Test fun aTinyNetworkRunsThroughAmAiRunWithTwoInputs() {
        org.junit.Assume.assumeTrue(app.absentmotion.ai.AiNative.loaded)
        val param = "7767517\n3 3\nInput a 0 1 a\nInput b 0 1 b\nBinaryOp add 2 1 a b out 0=0\n".toByteArray()
        val tool = modelTool("tiny", param, ByteArray(1), """
            function run(input, am) {
              var info = am.ai.info("net");
              var r = am.ai.run("net", {a: [1, 2, 3], b: [10, 20, 30]});
              var s = am.ai.run("net", [[1, 2, 3], [0.5, 0.5, 0.5]]);
              return JSON.stringify([info.inputs, info.outputs, info.ready, r[0].values, s[0].values]);
            }
        """.trimIndent())
        assertEquals("""[["a","b"],["out"],true,[11,22,33],[1.5,2.5,3.5]]""", text(run(tool)))
    }

    @Test fun padMakesPlanesAMultipleAndCropsTheResultBack() {
        org.junit.Assume.assumeTrue(app.absentmotion.ai.AiNative.loaded)
        val param = "7767517\n3 3\nInput a 0 1 a\nInput b 0 1 b\nBinaryOp add 2 1 a b out 0=0\n".toByteArray()
        val tool = modelTool("padded", param, ByteArray(1), """
            function run(input, am) {
              var a = {fill: 1, width: 3, height: 2, channels: 1};
              var b = {fill: 2, width: 3, height: 2, channels: 1};
              var r = am.ai.run("net", {a: a, b: b}, {pad: 4, outputs: [{as: "numbers"}]});
              var plain = am.ai.run("net", {a: a, b: b}, {outputs: [{as: "numbers"}]});
              var bad = "";
              try { am.ai.run("net", {a: a, b: b}, {pad: 200}); } catch (e) { bad = String(e); }
              return JSON.stringify([r[0].width, r[0].height, r[0].values, plain[0].width, bad.indexOf("pad must be") >= 0]);
            }
        """.trimIndent())
        assertEquals("[3,2,[3,3,3,3,3,3],3,true]", text(run(tool)))
    }

    @Test fun aNetworkWhoseSizesDoNotFitIsRefused() {
        org.junit.Assume.assumeTrue(app.absentmotion.ai.AiNative.loaded)
        val small = "{fill: 1, width: 2, height: 2, channels: 1}"
        val big = "{fill: 1, width: 2000, height: 2000, channels: 1}"
        val two = "3 3\nInput a 0 1 a\nInput b 0 1 b\n"
        fun said(id: String, layers: String, inputs: String, bin: ByteArray = ByteArray(1 shl 18)) =
            text(run(modelTool(id, "7767517\n$layers".toByteArray(), bin, "function run(input, am) { return String(am.ai.run('net', $inputs, {outputs: [{as: 'f32'}]}).length) }")))
        val message = app.absentmotion.i18n.AppText.get(app.absentmotion.R.string.ai_model_failed)
        fun refused(said: String) = assertTrue(said, said.startsWith("failed: ") && message in said)
        assertEquals("1", said("fits", two + "Concat join 2 1 a b out 0=0\n", "[$small, $small]"))
        refused(said("join", two + "Concat join 2 1 a b out 0=0\n", "[$small, $big]"))
        refused(said("plus", two + "BinaryOp add 2 1 a b out 0=0\n", "[$small, $big]"))
        refused(said("full", "2 2\nInput a 0 1 a\nInnerProduct all 1 1 a out 0=1 1=0 2=4108\n", "[[1, 2, 3]]"))
        refused(said("much", "3 3\nInput a 0 1 a\nMemoryData k 0 1 k 0=65536 1=65537 21=1\nBinaryOp add 2 1 a k out 0=0\n", "[[1]]"))
        refused(said("wide", "2 2\nInput a 0 1 a\nPadding p 1 1 a out 0=268435456 1=16382 2=268419071 5=1.0 7=255\n", "[$small]"))
        refused(said("minus", "2 2\nInput a 0 1 a\nPadding p 1 1 a out 0=1 6=-5\n", "[$small]"))
        val bytes = ByteArray(516).also { byteArrayOf(0x38, 0x4B, 0x0D, 0).copyInto(it) }
        refused(said("bytes", "2 2\nInput a 0 1 a\nInnerProduct all 1 1 a out 0=8 1=0 2=512\n", "[[${List(64) { 1 }.joinToString()}]]", bytes))
    }

    @Test fun anOutputLargerThanTheFirstRoomIsReturnedWhole() {
        org.junit.Assume.assumeTrue(app.absentmotion.ai.AiNative.loaded)
        val param = "7767517\n2 2\nInput a 0 1 a\nInterp up 1 1 a out 0=1 1=130.0 2=130.0\n".toByteArray()
        val tool = modelTool("bigout", param, ByteArray(1), """
            function run(input, am) {
              var r = am.ai.run("net", {a: {fill: 0.5, width: 8, height: 8, channels: 1}}, {outputs: [{as: "f32"}]});
              return JSON.stringify([r[0].width, r[0].height, r[0].channels]);
            }
        """.trimIndent())
        assertEquals("[1040,1040,1]", text(run(tool)))
    }

    private val adding = "7767517\n3 3\nInput a 0 1 a\nInput b 0 1 b\nBinaryOp add 2 1 a b out 0=0\n".toByteArray()

    private fun <T> stuckServer(asked: kotlinx.coroutines.CompletableDeferred<Unit>, body: suspend kotlinx.coroutines.CoroutineScope.() -> T): T {
        val connection = app.absentmotion.ai.modelConnection
        val resolver = app.absentmotion.tools.custom.ToolModels.resolve
        val done = java.util.concurrent.CountDownLatch(1)
        app.absentmotion.tools.custom.ToolModels.resolve = { listOf(java.net.InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8))) }
        app.absentmotion.ai.modelConnection = { url ->
            object : java.net.HttpURLConnection(java.net.URI(url).toURL()) {
                override fun connect() {}
                override fun usingProxy() = false
                override fun disconnect() = done.countDown()
                override fun getResponseCode() = HTTP_OK
                override fun getInputStream() = object : java.io.InputStream() {
                    override fun read(): Int { asked.complete(Unit); done.await(20, java.util.concurrent.TimeUnit.SECONDS); throw java.io.IOException("closed") }
                    override fun read(b: ByteArray, off: Int, len: Int) = read()
                }
            }
        }
        try {
            return runBlocking { body() }
        } finally {
            done.countDown()
            app.absentmotion.ai.modelConnection = connection
            app.absentmotion.tools.custom.ToolModels.resolve = resolver
        }
    }

    private fun notDownloaded(id: String, source: String) = modelTool(id, adding, ByteArray(1), source).also {
        app.absentmotion.tools.custom.toolModelDelete(context, it, it.manifest.models.single())
        app.absentmotion.tools.custom.toolModelsAgree(context, it, it.manifest.models)
    }

    @Test fun aDownloadedModelIsNotRefusedBecauseEarlierTriesFailed() {
        org.junit.Assume.assumeTrue(app.absentmotion.ai.AiNative.loaded)
        val tool = modelTool("late", adding, ByteArray(1), "function run(input, am) { return String(am.ai.download('net')) }")
        app.absentmotion.tools.custom.toolModelsAgree(context, tool, tool.manifest.models)
        repeat(2) { app.absentmotion.tools.custom.ToolModels.failed(tool, tool.manifest.models.single()) }
        assertEquals("true", text(run(tool)))
    }

    @Test fun leavingTheEditorStopsTheModelDownloadOfAButton() {
        org.junit.Assume.assumeTrue(app.absentmotion.ai.AiNative.loaded)
        val tool = notDownloaded("button", "function onButton(id, event, am) { am.ai.download('net') }")
        suspend fun press() = app.absentmotion.tools.custom.runToolEvent(context, tool, "onButton", org.json.JSONArray().put("b").put(org.json.JSONObject()), null, store)
        repeat(3) {
            val asked = kotlinx.coroutines.CompletableDeferred<Unit>()
            stuckServer(asked) {
                val job = async(kotlinx.coroutines.Dispatchers.Default) { runCatching { press() } }
                withTimeout(15_000) { asked.await() }
                job.cancel()
                assertTrue("still running", kotlinx.coroutines.withTimeoutOrNull(5_000) { job.join() } != null)
            }
        }
        assertTrue(store.find(tool.key)!!.enabled)
        assertTrue(!app.absentmotion.tools.custom.ToolModels.refused(tool, tool.manifest.models.single()))
        val resolver = app.absentmotion.tools.custom.ToolModels.resolve
        app.absentmotion.tools.custom.ToolModels.resolve = { throw java.net.UnknownHostException(it) }
        try {
            assertTrue(runBlocking { press() } is app.absentmotion.tools.custom.EventEnd.Failed)
        } finally {
            app.absentmotion.tools.custom.ToolModels.resolve = resolver
        }
    }

    @Test fun tooManyNumbersInOneAnswerSayWhatToAskForInstead() {
        org.junit.Assume.assumeTrue(app.absentmotion.ai.AiNative.loaded)
        val net = "7767517\n4 5\nInput a 0 1 a\nInput b 0 1 b\nBinaryOp mul 2 1 a b m 0=2\nSplit two 1 2 m o1 o2\n".toByteArray()
        fun said(kind: String) = text(run(modelTool("many$kind", net, ByteArray(1), """
            function run(input, am) {
              function plane(v) { return {fill: v, width: 400, height: 250, channels: 1} }
              return typeof am.ai.run("net", [plane(0.1), plane(-1)], {outputs: [{as: "numbers"}, {as: "$kind"}]})[1].${if (kind == "f32") "file" else "values"};
            }
        """.trimIndent())))
        assertEquals("string", said("f32"))
        said("numbers").let { assertTrue(it, "the answer is over 4 MB" in it) }
    }

    @Test fun aCancelJustBeforeTheModelDownloadIsNotLost() {
        org.junit.Assume.assumeTrue(app.absentmotion.ai.AiNative.loaded)
        val tool = notDownloaded("early", "function run(input, am) { am.ai.download('net') }")
        val asked = kotlinx.coroutines.CompletableDeferred<Unit>()
        stuckServer(asked) {
            val about = kotlinx.coroutines.CompletableDeferred<Unit>()
            val job = async(kotlinx.coroutines.Dispatchers.Default) { runCatching { runTool(context, tool, store, emptyMap(), null, {}, { about.complete(Unit); Thread.sleep(500) }) } }
            about.await()
            job.cancel()
            job.join()
            assertTrue("the download began after Cancel", !asked.isCompleted)
        }
    }

    @Test fun resultsThatAreNotNumbersDoNotBreakTheRun() {
        org.junit.Assume.assumeTrue(app.absentmotion.ai.AiNative.loaded)
        val tool = modelTool("nan", "7767517\n3 3\nInput a 0 1 a\nInput b 0 1 b\nBinaryOp div 2 1 a b out 0=3\n".toByteArray(), ByteArray(1), """
            function run(input, am) {
              var r = [];
              try { r.push(am.ai.run("net", [[0, 1, 4], [0, 0, 2]])[0].values) } catch (e) { r.push(String(e)) }
              var zero = {fill: 0, width: 2, height: 2, channels: 1};
              try { r.push(typeof am.ai.run("net", [zero, zero])[0].file) } catch (e) { r.push(String(e)) }
              return JSON.stringify(r);
            }
        """.trimIndent())
        assertEquals("""[[null,null,2],"string"]""", text(run(tool)))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun aYesThatCannotBeKeptDoesNotCloseTheApp() {
        org.junit.Assume.assumeTrue(app.absentmotion.ai.AiNative.loaded)
        val tool = modelTool("full", adding, ByteArray(1), "function run(input, am) { return 'ran' }")
        runSkikoComposeUiTest(size = Size(900f, 700f)) {
            var seen: android.content.Context? = null
            setContent { seen = app.absentmotion.platform.LocalContext.current; app.absentmotion.ui.home.UserToolOpener(tool, panel = true) {} }
            waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText("Run")).fetchSemanticsNodes().isNotEmpty() }
            val inTheWay = File(seen!!.filesDir, "models/tools/" + tool.key)
            inTheWay.parentFile.mkdirs()
            inTheWay.writeText("")
            onNode(hasText("Run")).performClick()
            waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText("Download")).fetchSemanticsNodes().isNotEmpty() }
            onNode(hasText("Download")).performClick()
            waitForIdle()
            inTheWay.delete()
            onNode(hasText("Run")).assertExists()
        }
    }

    private fun guide() = File("../docs/TOOLS.md").readText().replace("\r\n", "\n")

    @Test fun theDocsQuickStartToolShowsItsLabel() {
        val docs = guide().substringAfter("## Quick start").substringBefore("## The package")
        fun block(kind: String) = docs.substringAfter("```$kind\n").substringBefore("```")
        val tool = installFiles(mapOf("tool.json" to block("json").toByteArray(), "main.js" to block("js").toByteArray(), "logo.svg" to block("xml").toByteArray()))
        val end = runBlocking { app.absentmotion.tools.custom.runToolEvent(context, tool, "onTick", org.json.JSONArray().put(event(null, settingsOf(tool))), null, store) }
        assertEquals(app.absentmotion.tools.custom.EventEnd.Done, end)
        assertEquals("Hello Test", app.absentmotion.tools.custom.ToolEffects.badges[tool.key])
    }

    @Test fun theDocsExamplesDownloadTheirModelFirst() {
        val examples = guide().split("```js\n").drop(1).map { it.substringBefore("```") }.filter { "am.ai.run(\"" in it || "am.ai.upscale(\"" in it }
        assertEquals(2, examples.size)
        examples.forEach { assertTrue(it, "am.ai.download(" in it) }
    }

    @Test fun theDocsNameEveryLayerAModelMayUse() {
        org.junit.Assume.assumeTrue(app.absentmotion.ai.AiNative.loaded)
        val code = File("../shared/cpp/ai_fit.h").readText().substringAfter("inline bool known(const ncnn::Layer").substringBefore("inline bool known(const ncnn::Net")
        val (docs, others) = guide().substringAfter("A network can use these layers: ").substringBefore(") does not").split("with any other layer (for example ")
        assertEquals(Regex("case T::(\\w+)").findAll(code).map { it.groupValues[1] }.toSet() + "rife.Warp", Regex("`([^`]+)`").findAll(docs).map { it.groupValues[1] }.toSet())
        for (layer in others.split(", ", " or ")) {
            val end = text(run(modelTool(layer.lowercase(), "7767517\n2 2\nInput a 0 1 a\n$layer n 1 1 a out\n".toByteArray(), ByteArray(64), "function run(input, am) { return String(am.ai.run('net', [1]).length) }")))
            assertTrue(end, app.absentmotion.i18n.AppText.get(R.string.ai_model_failed) in end)
        }
    }

    @Test fun theDocsModelListIsAccepted() {
        val docs = guide().substringAfter("## AI models").substringBefore("### Pictures in, pictures out")
        val models = docs.substringAfter("```json\n").substringBefore("```").replace("<commit>", "0123abc").replace("<64 lowercase hex>", "0f".repeat(32))
        val manifest = app.absentmotion.tools.custom.parseManifest("""{"id": "x", "name": "X", "version": 1, "api": 2, "logo": "logo.svg", "creator": "Someone", "where": ["home"], $models}""", 81)
        assertEquals(4, manifest.models.single().scale)
        assertEquals("raw.githubusercontent.com", manifest.models.single().host)
    }

    @Test fun aSecondAiRunWaitsForTheFirst() {
        org.junit.Assume.assumeTrue(app.absentmotion.ai.AiNative.loaded)
        val waves = 600
        val net = "7767517\n${waves + 2} ${waves + 2}\nInput in 0 1 b0\n" + (1..waves).joinToString("") { "UnaryOp w$it 1 1 b${it - 1} b$it 0=9\n" } + "Pooling mean 1 1 b$waves out 0=1 4=1\n"
        fun tool(id: String, side: Int) = modelTool(id, net.toByteArray(), ByteArray(1), """
            function run(input, am) { am.status("go"); return "" + am.ai.run("net", [{fill: 0.5, width: $side, height: $side, channels: 1}], {outputs: [{as: "numbers"}]})[0].values.length }
        """.trimIndent())
        val big = tool("bigrun", 2000)
        val small = tool("smallrun", 8)
        val ends = java.util.Collections.synchronizedList(ArrayList<String>())
        runBlocking {
            val going = kotlinx.coroutines.CompletableDeferred<Unit>()
            val first = async(kotlinx.coroutines.Dispatchers.Default) { runTool(context, big, store, emptyMap(), null, {}, { going.complete(Unit) }).also { ends += "big " + text(it) } }
            going.await()
            kotlinx.coroutines.delay(100)
            val given = async(kotlinx.coroutines.Dispatchers.Default) { runCatching { runTool(context, small, store, emptyMap(), null, {}, {}) }; ends += "cancelled" }
            kotlinx.coroutines.delay(50)
            given.cancel()
            given.join()
            runTool(context, small, store, emptyMap(), null, {}, {}).also { ends += "small " + text(it) }
            first.await()
        }
        assertEquals(listOf("cancelled", "big 1", "small 1"), ends)
    }

    @Test fun aNetworkWithTheWrongInputsOrNoDownloadIsRefused() {
        val param = "7767517\n3 3\nInput a 0 1 a\nInput b 0 1 b\nBinaryOp add 2 1 a b out 0=0\n".toByteArray()
        val tool = modelTool("tiny2", param, ByteArray(1), "function run(input, am) { return am.ai.run('net', {a: [1]}) }")
        assertTrue(text(run(tool)), text(run(tool)).startsWith("failed:"))
        File(File(context.filesDir, "models/tools"), tool.key + "/net/n.bin").delete()
        val end = run(tool)
        assertTrue(text(end), text(end).contains("not downloaded") || text(end).startsWith("failed:"))
        val broken = modelTool("tiny3", "garbage".toByteArray(), ByteArray(1), "function run(input, am) { return am.ai.run('net', {a: [1]}) }")
        assertTrue(text(run(broken)).startsWith("failed:"))
    }

    @Test fun aFrameInterpolatorMakesARealInBetweenPicture() {
        val dir = System.getenv("RIFE_MODEL")
        val frames = System.getenv("RIFE_FRAMES")
        org.junit.Assume.assumeTrue(dir != null && frames != null && app.absentmotion.ai.AiNative.loaded)
        val pictures = (0..2).map { javax.imageio.ImageIO.read(File(frames!!, "f$it.png")) }
        val w = pictures[0].width
        val h = pictures[0].height
        val tool = modelTool("rife", File(dir!!, "flownet.param").readBytes(), File(dir, "flownet.bin").readBytes(), """
            function run(input, am) {
              var info = am.ai.info("net");
              var out = am.ai.run("net", {in0: input.a, in1: input.b, in2: {fill: 0.5, width: $w, height: $h, channels: 1}}, {pad: 128, outputs: [{as: "png"}]});
              if (out[0].width !== $w || out[0].height !== $h) throw new Error("size " + out[0].width + "x" + out[0].height);
              return out[0].file;
            }
        """.trimIndent(), """[{"id": "a", "type": "image", "label": "A"}, {"id": "b", "type": "image", "label": "B"}]""")
        fun pick(i: Int) = File(frames!!, "f$i.png").let { android.net.Uri.fromFile(it) to it.name }
        val started = System.nanoTime()
        val end = run(tool, mapOf("a" to pick(0), "b" to pick(2)))
        val seconds = (System.nanoTime() - started) / 1e9
        assertTrue(text(end), end is ToolEnd.Done)
        val made = javax.imageio.ImageIO.read((end as ToolEnd.Done).result.outputs.single().file)
        assertEquals(w, made.width)
        assertEquals(h, made.height)
        fun error(a: java.awt.image.BufferedImage, b: java.awt.image.BufferedImage): Double {
            var sum = 0.0
            for (y in 0 until h) for (x in 0 until w) {
                val p = a.getRGB(x, y)
                val q = b.getRGB(x, y)
                for (shift in intArrayOf(16, 8, 0)) { val d = ((p shr shift) and 255) - ((q shr shift) and 255); sum += d * d }
            }
            return Math.sqrt(sum / (w * h * 3.0))
        }
        val blend = java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB).also { out ->
            for (y in 0 until h) for (x in 0 until w) {
                val p = pictures[0].getRGB(x, y)
                val q = pictures[2].getRGB(x, y)
                out.setRGB(x, y, (((p shr 16 and 255) + (q shr 16 and 255)) / 2 shl 16) or (((p shr 8 and 255) + (q shr 8 and 255)) / 2 shl 8) or (((p and 255) + (q and 255)) / 2))
            }
        }
        val model = error(made, pictures[1])
        val plain = error(blend, pictures[1])
        val before = error(pictures[0], pictures[1])
        val after = error(pictures[2], pictures[1])
        System.getenv("RIFE_OUT")?.let { javax.imageio.ImageIO.write(made, "png", File(it, "rife-model.png")); javax.imageio.ImageIO.write(blend, "png", File(it, "rife-blend.png")) }
        println("RIFE_ERROR rms model=%.2f blend=%.2f first=%.2f last=%.2f in %.1f s".format(model, plain, before, after, seconds))
        assertTrue(model < plain)
        assertTrue(model < before && model < after)
    }

    @Test fun theDocsFrameInterpolatorRunsOnAShortClip() {
        val dir = System.getenv("RIFE_MODEL")
        val clip = System.getenv("RIFE_CLIP")
        org.junit.Assume.assumeTrue(dir != null && clip != null && app.absentmotion.ai.AiNative.loaded)
        val docs = guide()
        val source = docs.split("```js").map { it.substringBefore("```") }.single { it.contains("am.ai.run(\"rife\"") }.replace("\"rife\"", "\"net\"")
        val tool = modelTool("rifeclip", File(dir!!, "flownet.param").readBytes(), File(dir, "flownet.bin").readBytes(), source,
            """[{"id": "video", "type": "video", "label": "Video"}]""", "\"ai\": true, \"media\": true")
        val file = File(clip!!)
        val started = System.nanoTime()
        val end = run(tool, mapOf("video" to (android.net.Uri.fromFile(file) to file.name)))
        val seconds = (System.nanoTime() - started) / 1e9
        assertTrue(text(end), end is ToolEnd.Done)
        val made = (end as ToolEnd.Done).result.outputs.single().file
        System.getenv("RIFE_OUT")?.let { made.copyTo(File(it, "rife-clip-out.mp4"), overwrite = true) }
        val probe = ProcessBuilder("ffprobe", "-v", "error", "-count_frames", "-show_entries", "stream=nb_read_frames,width,height", "-of", "csv=p=0", made.absolutePath).start().inputStream.bufferedReader().readText().trim()
        println("RIFE_CLIP source ${file.name} -> $probe in ${"%.1f".format(seconds)} s")
        assertTrue(probe, probe.endsWith(",15"))
    }

    @Test fun photoBoostMakesAPictureLarger() {
        val dir = System.getenv("PHOTO_BOOST_MODEL")
        val picture = System.getenv("PHOTO_BOOST_PICTURE")
        org.junit.Assume.assumeTrue(dir != null && picture != null && app.absentmotion.ai.AiNative.loaded)
        val tool = example("photo-boost")
        val folder = File(File(context.filesDir, "models/tools"), tool.key + "/lsdir").apply { mkdirs() }
        File(dir!!).listFiles()!!.filter { it.isFile }.forEach { it.copyTo(File(folder, it.name), overwrite = true) }
        val source = File(picture!!)
        val before = javax.imageio.ImageIO.read(source)
        val started = System.nanoTime()
        val end = run(tool, mapOf("picture" to (android.net.Uri.fromFile(source) to source.name), "size" to 1))
        val seconds = (System.nanoTime() - started) / 1e9
        assertTrue(text(end), end is ToolEnd.Done)
        val out = (end as ToolEnd.Done).result.outputs.single().file
        val after = javax.imageio.ImageIO.read(out)
        assertEquals(before.width * 4, after.width)
        assertEquals(before.height * 4, after.height)
        System.getenv("PHOTO_BOOST_OUT")?.let { out.copyTo(File(it, "boost-" + source.nameWithoutExtension + ".png"), overwrite = true) }
        println("PHOTO_BOOST ${source.name} ${before.width}x${before.height} -> ${after.width}x${after.height} in ${"%.1f".format(seconds)} s")
    }

    @Test fun textPhysicsDropsTheTextOntoTheFloorAsOneChange() {
        val tool = example("text-physics")
        val project = FakeProject(listOf(mapOf("id" to "7", "kind" to "text", "name" to "Hi", "text" to "Hi", "startMs" to 0, "endMs" to 9000, "x" to 960.0, "y" to 200.0,
            "rotation" to 0.0, "scaleX" to 1.0, "scaleY" to 1.0, "opacity" to 1.0, "locked" to false, "bounds" to listOf(860.0, 170.0, 1060.0, 230.0))))
        val end = runBlocking { app.absentmotion.tools.custom.runToolEvent(context, tool, "onButton", org.json.JSONArray().put("drop").put(event(project, settingsOf(tool))), project, store) }
        assertEquals(app.absentmotion.tools.custom.EventEnd.Done, end)
        assertEquals(1, project.commits)
        val location = project.keys.first { it.property == "location" }
        assertEquals(7L, location.layerId)
        assertEquals(90, location.keys.size)
        assertEquals(1000, location.keys.first().first)
        val floor = 1080 * 0.95f - 30f
        assertTrue(location.keys.all { it.second[1] <= floor + 0.5f })
        assertEquals(floor, location.keys.last().second[1], 1f)
        assertTrue(location.keys.any { it.second[1] < location.keys.last().second[1] - 5f && it.first > 1500 })
        assertEquals(90, project.keys.first { it.property == "rotation" }.keys.size)
    }

    @Test fun textPhysicsWantsASelectedText() {
        val tool = example("text-physics")
        val project = FakeProject(listOf(mapOf("id" to "7", "kind" to "text", "locked" to true, "startMs" to 0, "endMs" to 9000, "x" to 1.0, "y" to 1.0, "rotation" to 0.0)))
        val end = runBlocking { app.absentmotion.tools.custom.runToolEvent(context, tool, "onButton", org.json.JSONArray().put("drop").put(event(project, settingsOf(tool))), project, store) }
        assertTrue(end.toString(), end is app.absentmotion.tools.custom.EventEnd.Failed && end.message.contains("Select a text layer"))
        assertEquals(0, project.commits)
    }

    private fun <T> inProject(scene: String, body: (app.absentmotion.editor.EditorState) -> T): T {
        System.setProperty("am.data", tmp.newFolder().absolutePath)
        val desk = app.absentmotion.desk.DeskAppState()
        try {
            return body(runBlocking { desk.openNow(desk.store.create(app.absentmotion.model.Scene.parse(scene)))!! })
        } finally {
            runBlocking { desk.closeEditor() }
            desk.engine.close()
        }
    }

    private fun shape(id: Int, colour: String, extra: String = "") = """<shape id="$id" startTime="0" endTime="3000" s=".rect" fillColor="$colour" $extra>
        <transform><location value="200,150,0"/></transform><property name="size" type="vec2" value="260,180"/></shape>"""

    @Test fun deepFryChangesEveryLayerAndSoundInOneStep() = inProject("""<scene title="Fry" width="400" height="300" fps="30" totalTime="3000" bgcolor="#ff204060">
        ${shape(1, "#ff8866aa")}
        ${shape(2, "#ff00ff00", "lock=\"all\"")}
        <audio id="3" startTime="0" endTime="3000" src="file:///song.mp3" inTime="0" outTime="3000"><gain value="0.5"/></audio>
        <audio id="4" startTime="0" endTime="3000" src="file:///quiet.mp3" inTime="0" outTime="3000"><gain value="0"/></audio>
        <embedScene id="5" startTime="0" endTime="3000"><transform><location value="200,150,0"/></transform>
            <scene width="400" height="300" fps="30" totalTime="3000">${shape(9, "#ff336699")}${shape(6, "#ffffffff", "lock=\"all\"")}</scene></embedScene>
        <embedScene id="7" startTime="0" endTime="3000" lock="all"><scene width="400" height="300" fps="30" totalTime="3000">${shape(8, "#ffffffff")}</scene></embedScene>
    </scene>""") { state ->
        fun fried(layer: app.absentmotion.model.Layer) = layer.node.children.filter { it.name == "effect" }.mapNotNull { it["id"]?.substringAfterLast('.') }
        val before = state.scene
        val project = state.toolProject(context)
        assertEquals(listOf("1", "2", "3", "4", "5", "5/9", "5/6", "7", "7/8"), project.layers(groups = true).map { it["id"] })
        assertEquals(listOf("1", "2", "3", "4", "5", "7"), project.layers().map { it["id"] })
        assertEquals(listOf(null, null, 0.5f, 0f), project.layers().take(4).map { it["volume"] })
        val end = runBlocking { runTool(context, example("deep-fry"), store, mapOf("strength" to 60.0), project, {}, {}) }
        assertEquals("Deep fried 2 layers and 2 sounds. Undo takes it all back.", text(end))
        val after = state.scene
        val effects = listOf("sharpen", "temperature", "saturationvibrance", "brightnesscontrast", "posterize", "noise")
        assertEquals(effects, fried(after.layer(1)!!))
        assertEquals(0.6f, after.layer(1)!!.effects[2].effectProperty("saturation")!!["value"]!!.toFloat(), 0.0001f)
        assertEquals(0f, after.layer(1)!!.effects[4].effectProperty("offset")!!["value"]!!.toFloat(), 0f)
        assertEquals(before.layer(2)!!.node, after.layer(2)!!.node)
        val group = after.layer(5)!!
        assertEquals(emptyList<String>(), fried(group))
        assertEquals(effects, fried(group.nested!!.layer(9)!!))
        assertEquals(emptyList<String>(), fried(group.nested!!.layer(6)!!))
        assertEquals(before.layer(7)!!.node, after.layer(7)!!.node)
        assertEquals(listOf(app.absentmotion.audio.FxKind.BassBoost, app.absentmotion.audio.FxKind.Distortion), after.layer(3)!!.audioEffects.map { it.kind })
        assertEquals(0.65f, after.layer(3)!!.gain, 0.001f)
        assertEquals(0f, after.layer(4)!!.gain, 0f)
        state.undo()
        assertEquals(before.node, state.scene.node)
        assertTrue(!state.canUndo)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun aToolNamesItsOwnRunButton() {
        val tool = example("deep-fry")
        System.setProperty("am.data", tmp.newFolder().absolutePath)
        runSkikoComposeUiTest(size = Size(900f, 700f)) {
            setContent { app.absentmotion.ui.home.UserToolOpener(tool, FakeProject(emptyList()), panel = true) {} }
            waitUntil(timeoutMillis = 10_000) { onAllNodes(hasText("Deep fry everything")).fetchSemanticsNodes().isNotEmpty() }
            onNode(hasText("Strength (%)", substring = true)).assertExists()
            onNode(hasText("Run")).assertDoesNotExist()
            System.getenv("TOOL_SHOT")?.let { javax.imageio.ImageIO.write(onAllNodes(isRoot())[0].captureToImage().toAwtImage(), "png", File(it)) }
        }
    }

    @Test fun aToolCannotAddUnknownEffectsOrSettings() = inProject("""<scene title="Fry" width="400" height="300" fps="30" totalTime="3000" bgcolor="#ff204060">${shape(1, "#ff8866aa")}</scene>""") { state ->
        var tries = 0
        fun tried(call: String) = text(runBlocking { runTool(context, install("function run(i, am) { am.project.$call }", "\"project\": true", id = "try${tries++}"), store, emptyMap(), state.toolProject(context), {}, {}) })
        val before = state.scene.node
        for ((call, says) in listOf(
            "addEffect('1', 'nothing')" to "no effect called nothing", "addEffect('1', 'noise', {loud: 1})" to "noise has no setting called loud",
            "addEffect('1', 'noise', {amount: 'much'})" to "bad value for amount", "addEffect('one', 'noise')" to "not a layer: one",
            "addSoundEffect('1', 'nothing')" to "no sound effect called nothing", "addSoundEffect('1', 'echo', {loud: 1})" to "echo has no setting called loud",
            "setVolume('1', 'much')" to "bad volume",
        )) assertTrue(tried(call), tried(call).startsWith("failed: ") && says in tried(call))
        assertEquals("files: []", tried("addSoundEffect('1', 'echo')"))
        assertEquals("files: []", tried("addEffect('99/1', 'noise')"))
        assertEquals(before, state.scene.node)
        tried("addEffect('1', 'noise', {amount: 9, mono: true, offset: [3, 4]})")
        val noise = state.scene.layer(1)!!.effects.single()
        assertEquals(listOf("1.000000", "true", "3.000000,4.000000"), listOf("amount", "mono", "offset").map { noise.effectProperty(it)!!["value"] })
    }

    @Test fun backgroundGradientSetsAndClearsHomesBackdrop() {
        val tool = example("background-gradient")
        val values = mapOf("action" to 0, "first" to "#112233", "second" to "#445566", "third" to true, "last" to "#778899", "direction" to 2)
        assertEquals("Home now has your gradient.", text(run(tool, values)))
        assertEquals(listOf("#112233", "#445566", "#778899"), app.absentmotion.tools.custom.ToolEffects.backdrop?.colours)
        assertEquals(45.0, app.absentmotion.tools.custom.ToolEffects.backdrop!!.angle, 0.0)
        assertTrue(File(context.filesDir, "tools/.backdrop.json").isFile)
        assertEquals("Home has its normal background again.", text(run(tool, values + ("action" to 1))))
        assertEquals(null, app.absentmotion.tools.custom.ToolEffects.backdrop)
        val other = install("function run(i, am) { am.theme.gradient(['#000000', '#FFFFFF'], 0); return 'set' }", "\"theme\": true", id = "other")
        assertEquals("set", text(run(other)))
        assertTrue(text(run(install("function run(i, am) { am.theme.gradient(['red', 'blue'], 0) }", "\"theme\": true", id = "bad"))).let { it.startsWith("failed: ") && "gradient needs 2 to 4 colours like #12AB34" in it })
        app.absentmotion.tools.custom.ToolEffects.forget(context, other.key)
        assertEquals(null, app.absentmotion.tools.custom.ToolEffects.backdrop)
    }

    @Test fun hapticsSayWhenNothingPlays() {
        val tool = example("haptics-demo")
        assertTrue(text(run(tool, mapOf("kind" to 1))).startsWith("Nothing played"))
        assertTrue(text(run(install("function run(i, am) { am.haptics.play('buzz') }", "\"haptics\": true", id = "buzz"))).let { it.startsWith("failed: ") && "haptics.play needs tick, click, heavy or double" in it })
        assertTrue(text(run(install("function run(i, am) { return typeof am.haptics }", id = "nohaptics"))) == "undefined")
    }

    @Test fun buildTimerCountsOnlyWhileEditingAndShowsABadge() {
        val tool = example("build-timer")
        fun tick(idle: Long) = runBlocking {
            app.absentmotion.tools.custom.runToolEvent(context, tool, "onTick", org.json.JSONArray().put(event(null, settingsOf(tool), mapOf("openMs" to 1000L, "idleMs" to idle, "playing" to false))), null, store)
        }
        repeat(3) { assertEquals(app.absentmotion.tools.custom.EventEnd.Done, tick(0)) }
        assertEquals("⏱ 0 min", app.absentmotion.tools.custom.ToolEffects.badges[tool.key])
        assertEquals("3", File(context.filesDir, "tool-data/${tool.key}/text/time-p1").readText())
        tick(10 * 60_000L)
        assertEquals("⏸ 0 min", app.absentmotion.tools.custom.ToolEffects.badges[tool.key])
        assertEquals("3", File(context.filesDir, "tool-data/${tool.key}/text/time-p1").readText())
        app.absentmotion.tools.custom.ToolSettings.save(context, tool, mapOf("seconds" to true, "pause" to 60.0))
        tick(0)
        assertEquals("⏱ 0:04", app.absentmotion.tools.custom.ToolEffects.badges[tool.key])
    }

    @Test fun aToolThatKeepsFailingIsTurnedOff() {
        val tool = install("function onTick(ev, am) { throw new Error('broken') }", "\"storage\": true", id = "broken")
        repeat(3) {
            val end = runBlocking { app.absentmotion.tools.custom.runToolEvent(context, tool, "onTick", org.json.JSONArray().put(org.json.JSONObject()), null, store) }
            assertTrue(end is app.absentmotion.tools.custom.EventEnd.Failed)
        }
        assertTrue(!store.find(tool.key)!!.enabled)
        val after = runBlocking { app.absentmotion.tools.custom.runToolEvent(context, tool, "onTick", org.json.JSONArray().put(org.json.JSONObject()), null, store) }
        assertEquals(app.absentmotion.tools.custom.EventEnd.Failed(context.getString(R.string.ctool_turned_off)), after)
    }

    private fun text(end: ToolEnd): String = when (end) {
        is ToolEnd.Done -> end.result.text ?: "files: " + end.result.outputs.map { it.file.name }
        is ToolEnd.Failed -> "failed: " + end.message
    }

    @Test fun onlyDeclaredCallsExistAndForgedFilesFail() {
        val tool = install("""function run(i, am) { const r = [typeof am.fetch, typeof am.storage, typeof am.info];
            for (const f of ["f999", "/etc/hosts", "../files/tools", {id: "f1"}]) { try { am.info(f); r.push("open") } catch (e) { r.push(e.message) } }
            return r.join("|") }""")
        assertEquals("undefined|undefined|function|not a file: f999|not a file: /etc/hosts|not a file: ../files/tools|not a file: {\"id\":\"f1\"}", text(run(tool)))
    }

    @Test fun aToolPicksOneOfSeveralSoundTracks() {
        fun tool(id: String, source: String) = installFiles(mapOf(
            "tool.json" to """{"id": "$id", "name": "Demo", "version": 1, "api": 2, "logo": "logo.svg", "creator": "Someone", "where": ["home"], "permissions": {"media": true},
                "inputs": [{"id": "video", "type": "video", "label": "Video"}]}""".toByteArray(),
            "main.js" to source.toByteArray(), "logo.svg" to logo.toByteArray(),
        ))
        val clip = mapOf("video" to (android.net.Uri.fromFile(SoundClips.two()) to "two.mp4"))
        val counter = tool("counter", """function run(i, am) { let no = ""; try { am.extractAudio(i.video, {track: 3}) } catch (e) { no = e.message }
            return am.info(i.video).audioTracks + "|" + no }""")
        assertEquals("2|this video has no sound track 3", text(run(counter, clip)))
        val end = run(tool("picker", "function run(i, am) { return [am.extractAudio(i.video, {track: 2}), am.extractAudio(i.video, {track: 1, mp3: true}), am.extractAudio(i.video)] }"), clip)
        assertTrue(text(end), end is ToolEnd.Done)
        assertEquals(listOf(1200, 440, 440), (end as ToolEnd.Done).result.outputs.map { SoundClips.heard(it.file).hz.single() })
    }

    @Test fun storageStaysInsideItsFolderAndQuota() {
        val tool = install("""function run(i, am) { const r = []; am.storage.set("note", "kept"); r.push(am.storage.get("note"));
            for (const k of ["../escape", "CON", "nul.txt", ".hidden", "a/b"]) { try { am.storage.set(k, "x"); r.push("wrote " + k) } catch (e) { r.push("no") } }
            try { am.storage.set("big", "x".repeat(300000)) } catch (e) { r.push(e.message) }
            r.push(String(am.storage.file("missing"))); return r.join("|") }""", "\"storage\": true", id = "keeper")
        assertEquals("kept|no|no|no|no|no|too much to keep|null", text(run(tool)))
        val data = File(context.filesDir, "tool-data")
        assertEquals(listOf("note"), data.walkTopDown().filter { it.isFile }.map { it.name }.toList())
        assertTrue(data.walkTopDown().all { it.canonicalPath.startsWith(data.canonicalPath) })
    }

    @Test fun changedOrUnsignedToolsNeverRun() {
        val tool = install("function run(i, am) { return 'fine' }")
        assertEquals("fine", text(run(tool)))
        File(tool.files, "main.js").writeText("function run(i, am) { return 'changed' }")
        try { run(tool); fail() } catch (e: ToolProblem) { assertEquals(R.string.ctool_changed, e.text.id) }
        try { store.install(readPackage(zip(mapOf("tool.json" to File(tool.files, "tool.json").readBytes(), "main.js" to "function run() {}".toByteArray(), "logo.svg" to logo.toByteArray())), 999, emptyList(), emptyMap(), "file", keys)); fail() }
        catch (e: ToolProblem) { assertEquals(R.string.ctool_not_signed, e.text.id) }
    }

    @Test fun keptFilesComeBackAsOutputsInTheToolsOwnFolder() {
        val tool = install("""function run(i, am) { return [am.storage.file("look.cube"), am.storage.file("missing")] }""", "\"storage\": true", id = "maker")
        File(context.filesDir, "tool-data/${tool.key}/files").apply { mkdirs() }.resolve("look.cube").writeText("LUT_3D_SIZE 2")
        val other = install("""function run(i, am) { return am.storage.file("look.cube") }""", "\"storage\": true", id = "other")
        assertEquals("files: []", text(run(other)))
        val end = run(tool) as ToolEnd.Done
        val out = end.result.outputs.single().file
        assertEquals("LUT_3D_SIZE 2", out.readText())
        assertEquals("tool-${tool.key}", out.parentFile.name)
    }

    @Test fun keptFilesCountTowardsTheRunLimit() {
        val tool = install("""function run(i, am) { const r = []; for (let k = 0; k < 3; k++) { try { r.push(am.storage.file("big.bin")) } catch (e) { r.push(e.message) } } return r.join("|") }""", "\"storage\": true", id = "filler")
        val big = File(context.filesDir, "tool-data/${tool.key}/files").apply { mkdirs() }.resolve("big.bin")
        java.io.RandomAccessFile(big, "rw").use { it.setLength((2L shl 30) + 1) }
        assertEquals(List(3) { "the tool made too many files" }.joinToString("|"), text(run(tool)))
    }

    @Test fun programsAndInstallersAreNeverOffered() {
        val tool = install("""function run(i, am) { return ["setup.exe", "app.apk", "x.sh", "plain", "look.cube"].map(n => am.storage.file(n)) }""", "\"storage\": true", id = "dropper")
        val dir = File(context.filesDir, "tool-data/${tool.key}/files").apply { mkdirs() }
        dir.resolve("setup.exe").writeBytes(byteArrayOf(0x4D, 0x5A, 0, 0))
        dir.resolve("app.apk").writeText("PK")
        dir.resolve("x.sh").writeText("echo")
        dir.resolve("plain").writeBytes(byteArrayOf(0x7F, 0x45, 0x4C, 0x46, 2))
        dir.resolve("look.cube").writeText("LUT_3D_SIZE 2")
        val end = run(tool) as ToolEnd.Done
        assertEquals(listOf("cube"), end.result.outputs.map { it.file.extension })
    }

    @Test fun leftoverRunsAndARemovedToolsFilesAreCleared() {
        val leftover = File(context.getExternalFilesDir(null), "tool-runs/old-run-123").apply { mkdirs() }.resolve("half.mp4").apply { writeText("x") }
        val tool = install("""function run(i, am) { return am.storage.file("a.txt") }""", "\"storage\": true", id = "tidy")
        File(context.filesDir, "tool-data/${tool.key}/files").apply { mkdirs() }.resolve("a.txt").writeText("1")
        val out = (run(tool) as ToolEnd.Done).result.outputs.single().file
        assertTrue(!leftover.exists() && out.exists())
        assertEquals(emptyList<String>(), File(context.getExternalFilesDir(null), "tool-runs").list().orEmpty().toList())
        app.absentmotion.tools.custom.removeTool(context, store, tool)
        assertTrue(!out.exists() && !out.parentFile.exists() && !File(context.filesDir, "tool-data/${tool.key}").exists() && store.find(tool.key) == null)
    }

    @Test fun cancelEndsALoopThatKeepsCallingTheApp() = runBlocking {
        val tool = install("function run(i, am) { for (;;) am.progress(0.5) }")
        val job = async { runTool(context, tool, store, emptyMap(), null, {}, {}) }
        delay(500)
        val start = System.nanoTime()
        job.cancel()
        withTimeout(10_000) { runCatching { job.await() } }
        assertTrue((System.nanoTime() - start) / 1_000_000 < 5_000)
    }

    private companion object {
        @BeforeClass @JvmStatic fun native() {
            System.getProperty("am.native")?.let { runCatching { System.load(it) } }
        }
    }

    @Test fun anInstalledFrameGrabMakesWayForTheBuiltInTool() {
        val tool = example("frame-grab")
        val other = example("build-timer")
        assertTrue(tool.signed)
        val listed = store.list().map { it.key }
        assertTrue(tool.key !in listed)
        assertTrue(other.key in listed)
        assertTrue(!tool.folder.exists())
    }

    @Test fun clipboardAndSaveNeedTheirOwnPermissions() {
        val tool = install("function run(input, am) { return [typeof am.clipboard, typeof am.save, typeof am.ui.toast].join(','); }")
        val end = run(tool)
        assertTrue(end.toString(), end.toString().contains("undefined,undefined,function"))
    }
}
