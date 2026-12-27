package app.absentmotion.tools.custom

import app.absentmotion.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.Signature
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread
import kotlin.system.exitProcess

object RedTeamChild {
    @JvmStatic fun main(args: Array<String>) {
        System.load(args[0])
        val source = File(args[1]).readText()
        val stopAfterMs = args[2].toLong()
        lateinit var host: ToolJsHost
        host = ToolJsHost { _, a -> ("R" + String(a, Charsets.UTF_8)).toByteArray() }
        thread(isDaemon = true) { Thread.sleep(stopAfterMs); host.stop = true }
        val outcome = ToolJs.run(source, "{}", listOf("echo"), host, JsLimits(ticksBetweenCalls = 2_000, ticksTotal = 20_000, msBetweenCalls = 3_000))
        println("OUTCOME $outcome")
        fun left() = Thread.getAllStackTraces().keys.count { it.name == "tool" }
        val until = System.nanoTime() + 5_000_000_000
        while (left() > 0 && System.nanoTime() < until) Thread.sleep(50)
        println("LEFT ${left()}")
        System.out.flush()
        exitProcess(0)
    }
}

class ToolRedTeamTest {
    @get:Rule val temp = TemporaryFolder()

    private val lib: File? = File("build/hostjs").listFiles { f -> f.name.startsWith("libamtool.") }?.firstOrNull()

    private class Child(val finished: Boolean, val exit: Int?, val output: String, val seconds: Double)

    private fun child(source: String, budgetSeconds: Long, stopAfterMs: Long = 1_000): Child {
        Assume.assumeTrue("build it with tools/tool_js.sh --lib", lib != null)
        val script = temp.newFile().apply { writeText(source) }
        val java = File(System.getProperty("java.home"), "bin/java").path
        val start = System.nanoTime()
        val process = ProcessBuilder(
            java, "-Xmx256m", "-XX:ErrorFile=${temp.root.path}/hs_err_%p.log", "-XX:-CreateCoredumpOnCrash",
            "-cp", System.getProperty("java.class.path"), RedTeamChild::class.java.name, lib!!.absolutePath, script.path, stopAfterMs.toString(),
        ).redirectErrorStream(true).start()
        val out = StringBuffer()
        val reader = thread(isDaemon = true) { runCatching { out.append(process.inputStream.bufferedReader().readText()) } }
        val finished = process.waitFor(budgetSeconds, TimeUnit.SECONDS)
        if (!finished) process.destroyForcibly().waitFor(10, TimeUnit.SECONDS)
        reader.join(3_000)
        return Child(finished, if (finished) process.exitValue() else null, out.toString(), (System.nanoTime() - start) / 1e9)
    }

    private fun Child.summary(): String {
        val crash = temp.root.listFiles { f -> f.name.startsWith("hs_err") }.orEmpty().flatMap { f ->
            f.readLines().let { lines -> lines.indices.filter { lines[it].startsWith("# SIG") || lines[it].startsWith("# Problematic frame") }.flatMap { listOf(lines[it], lines.getOrElse(it + 1) { "" }) } }
        }
        val lines = output.lineSequence().filter { it.isNotBlank() && !it.startsWith("WARNING") }.take(6).toList()
        return "finished=$finished exit=$exit after ${"%.1f".format(seconds)} s, output: " + (lines + crash).joinToString(" | ")
    }

    private fun Child.ok() = finished && exit == 0 && "OUTCOME" in output

    @Test fun deepIteratorHelperChainMustNotCrashTheApp() {
        val shallow = child("function run(i, am) { let it = [1, 2].values(); for (let k = 0; k < 100; k++) it = it.map(x => x); return it.next().value }", 60, stopAfterMs = 60_000)
        assertTrue(shallow.summary(), shallow.ok() && "OUTCOME Done(json=1)" in shallow.output)
        for (helper in listOf("map(x => x)", "filter(x => true)", "take(5)")) {
            val c = child("function run(i, am) { let it = [1, 2].values(); for (let k = 0; k < 100000; k++) it = it.$helper; return it.next().value }", 60, stopAfterMs = 60_000)
            assertTrue("a chain of $helper killed the process: " + c.summary(), c.ok())
        }
    }

    @Test fun stopAndTimeLimitsMustEndEveryTool() {
        val polled = child("function run(i, am) { for (;;) {} }", 15)
        assertTrue(polled.summary(), polled.ok() && polled.seconds < 10)
        val scripts = listOf(
            "function run(i, am) { return Array.prototype.reverse.call({length: 2 ** 53 - 1}) }",
            "function run(i, am) { return Array.prototype.join.call({length: 2 ** 53 - 1}, '') }",
            "function run(i, am) { const x = (1n << 1000000n) - 1n; for (;;) String(x) }",
        )
        for (s in scripts) {
            val c = child(s, 15)
            assertTrue("stop after 1 s and a 3 s time limit did not end the tool: $s\n" + c.summary(), c.ok())
        }
    }







    @Test fun stopMustEndTheThreadOfOneHugeCall() {
        val scripts = listOf(
            "'a'.repeat(1.2e7).indexOf('a'.repeat(6e6) + 'b')",
            "'a'.repeat(1.2e7).lastIndexOf('a'.repeat(6e6) + 'b')",
            "'a'.repeat(1.2e7).split('a'.repeat(6e6) + 'b')",
            "'a'.repeat(1.2e7).replaceAll('a'.repeat(6e6) + 'b', '')",
            "const p = 'x'.repeat(1e7), a = p + 'a', b = p + 'b'; a.charCodeAt(1); b.charCodeAt(1); Array.from({length: 100000}, (_, k) => k % 2 ? a : b).sort()",
            "('\\u0301\\u0323'.repeat(1.5e6)).normalize('NFD')",
            "const h = []; h.length = 60000000; [].concat(...Array(60000).fill(h))",
            "const o = {}; for (let k = 0; k < 300000; k++) o['k' + k] = 1; Object.assign({}, ...Array(60000).fill(o))",
            "JSON.stringify(Array(1000000).fill({}), Array.from({length: 200000}, (_, k) => 'k' + k))",
            "new RegExp('[\\\\p{L}\\\\P{L}]'.repeat(4e6), 'u')",
        )
        for (s in scripts) {
            val c = child("function run(i, am) { $s }", 30, stopAfterMs = 500)
            assertTrue("a stopped tool still kept a processor core busy: $s\n" + c.summary(), c.ok() && "LEFT 0" in c.output)
        }
    }

    @Test fun localHeadersMustAgreeWithTheCentralDirectory() {
        val manifest = manifestJson().toByteArray()
        val shown = "function run(i, am) { return 1 }\n".toByteArray()
        val real = shown + "function run(i, am) { return [typeof globalThis, Object.keys(am)] }\n".toByteArray()
        val zip = rawZip(listOf(RawEntry("tool.json", manifest), RawEntry("main.js", real)))
        val local = 30 + "tool.json".length + manifest.size
        fun put32(at: Int, v: Long) { for (b in 0 until 4) zip[at + b] = (v ushr (8 * b)).toByte() }
        put32(local + 14, CRC32().apply { update(shown) }.value)
        put32(local + 18, shown.size.toLong())
        put32(local + 22, shown.size.toLong())
        val streamed = HashMap<String, String>()
        runCatching {
            ZipInputStream(zip.inputStream()).use { z -> while (true) { val e = z.nextEntry ?: break; streamed[e.name] = z.readBytes().decodeToString() } }
        }
        try {
            val files = unzipTool(zip)
            fail("accepted a package whose local header disagrees with the central directory; a streaming unzipper shows main.js = ${streamed["main.js"]?.trim()}, the app runs ${files.getValue("main.js").decodeToString().trim()}")
        } catch (e: ToolProblem) {
            assertEquals(R.string.ctool_bad_zip, e.text.id)
        }
    }

    private fun js(source: String, calls: List<String> = listOf("echo", "stop"), seen: MutableList<String> = ArrayList()): JsOutcome {
        Assume.assumeTrue("build it with tools/tool_js.sh --lib", lib != null && loaded)
        lateinit var host: ToolJsHost
        host = ToolJsHost { index, args ->
            val text = String(args, Charsets.UTF_8)
            seen += calls[index] + " " + text
            when (calls[index]) {
                "stop" -> { host.stop = true; "Rnull".toByteArray() }
                else -> ("R$text").toByteArray()
            }
        }
        return ToolJs.run(source, "{}", calls, host, JsLimits(ticksBetweenCalls = 2_000, ticksTotal = 20_000, msBetweenCalls = 5_000))
    }

    @Test fun heldBridgeReentrancyAndHostileArguments() {
        val seen = ArrayList<String>()
        assertEquals(JsOutcome.Done("[[[1]]]"), js("function run(i, am) { return am.echo({toJSON() { return am.echo({toJSON() { return am.echo(1) }}) }}) }", seen = seen))
        assertEquals(3, seen.size)
        assertEquals(JsOutcome.Stopped, js("function run(i, am) { return am.echo({get a() { am.stop(); return 1 }}) }"))
        assertEquals(JsOutcome.Stopped, js("function run(i, am) { globalThis.A = am; return {toJSON() { A.stop(); for (;;) {} }} }"))
        assertTrue(js("function run(i, am) { const a = []; a.push(a); return am.echo(a) }") is JsOutcome.Failed)
        assertTrue(js("function run(i, am) { let a = []; for (let k = 0; k < 300000; k++) a = [a]; return am.echo(a) }") is JsOutcome.Failed)
        assertTrue(js("function run(i, am) { return JSON.parse('['.repeat(200000)) }") is JsOutcome.Failed)
        assertTrue(js("function run(i, am) { return [new am.echo(), Reflect.construct(am.echo, [])] }") is JsOutcome.Failed)
        assertTrue(js("function run(i, am) { am.storage = 1; return 1 }", calls = listOf("echo", "storage.get")) is JsOutcome.Failed)
    }

    @Test fun heldNoCodeFromStringsThroughNewerBuiltIns() {
        for (code in listOf(
            "Error.prepareStackTrace = (e, s) => s; const f = new Error().stack[0].getFunction(); return f.constructor('return 1')()",
            "return Iterator.prototype.constructor.constructor('return 1')()",
            "return Object.getPrototypeOf([].values().map(x => x)).constructor.constructor('return 1')()",
            "return new DisposableStack().dispose.constructor('return 1')()",
            "return Array.fromAsync.constructor('return 1')()",
            "return (async function() {}).constructor('return 1')",
        )) {
            assertTrue(code, js("function run(i, am) { $code }") is JsOutcome.Failed)
        }
        assertEquals(JsOutcome.Done("[\"undefined\",\"undefined\",\"undefined\",\"undefined\",\"undefined\"]"),
            js("function run(i, am) { return [typeof Proxy, typeof Uint8Array, typeof WeakRef, typeof FinalizationRegistry, typeof SharedArrayBuffer] }"))
    }

    @Test fun heldNetworkPolicyEdges() {
        val hosts = listOf("api.example.com")
        for (url in listOf("https://[::ffff:7f00:1]/", "https://2130706433/", "https://0x7f000001/", "https://api.example.com:443@evil.com/", "https://api.example.com%2eevil.com/",
            "https://api.example.com。evil.com/", "https://api.example.com/ Host: evil.com", "https://API.EXAMPLE.COM.:443/", "https://api.example.com:0443x/")) {
            try { targetOf(url, hosts, false); fail(url) } catch (_: ToolStop) {}
        }
        assertEquals("/a%0d%0aHost:%20evil", targetOf("https://api.example.com/a%0d%0aHost:%20evil", hosts, false).path)
        for (ip in listOf("::ffff:10.0.0.1", "::10.0.0.1", "64:ff9b::192.168.0.1", "2002:0a00:0001::", "fec0::1", "ff02::1", "0.1.2.3", "198.18.0.1")) {
            assertFalse(ip, publicAddress(InetAddress.getByName(ip)))
        }
        ServerSocket(0).use { server ->
            val hits = ArrayList<String>()
            thread(isDaemon = true) {
                repeat(3) {
                    val s = runCatching { server.accept() }.getOrNull() ?: return@thread
                    s.use { val line = it.getInputStream().bufferedReader().readLine().orEmpty(); synchronized(hits) { hits += line }
                        it.getOutputStream().write("HTTP/1.1 302 Found\r\nLocation: https://api.example.com:8443/x\r\n\r\n".toByteArray()) }
                }
            }
            val http = ToolHttp(hosts, false, { listOf(InetAddress.getByName("93.184.216.34")) }, open = { _, _ -> Socket("127.0.0.1", server.localPort) })
            try { http.text("https://api.example.com/a", 100); fail() } catch (_: ToolStop) {}
            assertEquals(1, hits.size)
        }
    }


    private companion object {
        val loaded: Boolean = run {
            val lib = File("build/hostjs").listFiles { f -> f.name.startsWith("libamtool.") }?.firstOrNull() ?: return@run false
            runCatching { System.load(lib.absolutePath) }.isSuccess
        }
    }
}
