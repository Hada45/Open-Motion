package app.absentmotion.pc

import app.absentmotion.tools.custom.KeyChange
import app.absentmotion.tools.custom.ProjectMedia
import app.absentmotion.tools.custom.ToolEnd
import app.absentmotion.tools.custom.ToolProject
import app.absentmotion.tools.custom.ToolStore
import app.absentmotion.tools.custom.TrustKey
import app.absentmotion.tools.custom.runTool
import app.absentmotion.tools.custom.signedMessage
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DeskToolFramesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val context by lazy {
        val root = tmp.newFolder("data")
        object : android.content.Context() {
            override val filesDir = File(root, "files").apply { mkdirs() }
            override val cacheDir = File(root, "cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = File(root, "external").apply { mkdirs() }
        }
    }
    private val pair = java.security.KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val keys = listOf(TrustKey("unit", java.util.Base64.getEncoder().encodeToString(pair.public.encoded)))
    private val store by lazy { ToolStore(File(context.filesDir, "tools"), 999, keys) }
    private val logo = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="currentColor"><path d="M4 4L20 20"/></svg>"""
    private val memoryWasm = byteArrayOf(0x00, 0x61, 0x73, 0x6d, 0x01, 0x00, 0x00, 0x00, 0x05, 0x03, 0x01, 0x00, 0x01, 0x07, 0x0a, 0x01, 0x06, 0x6d, 0x65, 0x6d, 0x6f, 0x72, 0x79, 0x02, 0x00)
    private val wav = ByteArray(4044).also { "RIFF".toByteArray().copyInto(it, 0); "WAVE".toByteArray().copyInto(it, 8); for (i in 44 until it.size) it[i] = (i * 7).toByte() }

    private fun install(source: String, perms: String): app.absentmotion.tools.custom.InstalledTool {
        val manifest = """{"id": "frames", "name": "Frames", "version": 1, "api": 2, "logo": "logo.svg", "creator": "Someone", "where": ["editor"], "window": "panel", "permissions": {$perms}, "inputs": []}"""
        val files = mapOf("tool.json" to manifest.toByteArray(), "main.js" to source.toByteArray(), "logo.svg" to logo.toByteArray(), "mem.wasm" to memoryWasm, "boom.wav" to wav)
        val sig = java.security.Signature.getInstance("Ed25519").run { initSign(pair.private); update(signedMessage(files)); sign() }
        val signed = files + ("signature.json" to """{"key": "unit", "signature": "${java.util.Base64.getEncoder().encodeToString(sig)}"}""".toByteArray())
        val zip = tmp.newFile("tool.amtool")
        ZipOutputStream(zip.outputStream()).use { z -> signed.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        return store.install(store.review(zip, "file"))
    }

    private class Project(val video: File) : ToolProject {
        val adds = ArrayList<Pair<File, Long>>()
        override fun info(): Map<String, Any?> = mapOf("id" to "p1", "name" to "Test", "width" to 1920, "height" to 1080, "fps" to 30, "durationMs" to 10_000, "timeMs" to 0)
        override fun layers(groups: Boolean): List<Map<String, Any?>> = emptyList()
        override suspend fun commit(adds: List<Pair<File, Long>>, keys: List<KeyChange>, changes: List<app.absentmotion.tools.custom.LayerChange>) {
            this.adds += adds.map { (f, at) -> f.copyTo(File(f.parentFile.parentFile, "kept-" + f.name), overwrite = true) to at }
        }
        override fun media() = listOf(ProjectMedia(android.net.Uri.fromFile(video), video.name, "video/mp4", listOf(5L)))
    }

    @Test fun aToolReadsFramesOfAProjectVideoAndPutsAVideoAndItsSoundBack() {
        val video = File("../testdata/media/test-video.mp4").absoluteFile
        val tool = install("""
            function run(input, am) {
                const clip = am.project.media().find(m => m.kind == "video");
                const shots = am.frames(clip.file, {from: 0, to: 400, step: 100, side: 64});
                const raw = am.frames(clip.file, {times: [0], side: 32, as: "rgba"});
                const made = am.encode(shots.map(s => s.file), {fps: 12});
                const back = am.encode([raw[0].file, raw[0].file], {fps: 2, width: raw[0].width, height: raw[0].height});
                const sound = am.asset("boom.wav");
                const mem = am.wasm.load("mem.wasm");
                const size = mem.readFile(sound, 0);
                const head = mem.text(0, 4);
                const copy = mem.writeFile(0, size, "copy.wav");
                const pixels = mem.readFile(raw[0].file, 8192);
                am.project.addMedia(made, {at: 0});
                am.project.addMedia(back, {at: 500});
                am.project.addMedia(sound, {at: 1000});
                am.project.addMedia(copy, {at: 2000});
                try { am.project.addMedia(raw[0].file); return "raw frames were added" } catch (e) {}
                return JSON.stringify({shots: shots.length, w: shots[0].width, h: shots[0].height, rawSide: Math.max(raw[0].width, raw[0].height), times: shots.map(s => Math.round(s.ms / 100)), assets: am.assets(), size, head, pixels, layers: clip.layers});
            }
        """.trimIndent(), "\"media\": true, \"project\": true")
        assertTrue(tool.manifest.panel)
        val project = Project(video)
        val end = runBlocking { runTool(context, tool, store, emptyMap(), project, {}, {}) }
        if (end is ToolEnd.Failed) fail(end.message + " " + end.log)
        val result = org.json.JSONObject((end as ToolEnd.Done).result.text!!)
        assertEquals(5, result.getInt("shots"))
        assertEquals(64, maxOf(result.getInt("w"), result.getInt("h")))
        assertEquals(32, result.getInt("rawSide"))
        assertEquals(JSONArray(listOf(0, 1, 2, 3, 4)).toString(), result.getJSONArray("times").toString().replace(".0", ""))
        assertEquals(JSONArray(listOf("boom.wav")).toString(), result.getJSONArray("assets").toString())
        assertEquals(wav.size, result.getInt("size"))
        assertEquals("RIFF", result.getString("head"))
        assertTrue(result.getInt("pixels") > 0)
        assertEquals(listOf(0L, 500L, 1000L, 2000L), project.adds.map { it.second })
        val videos = project.adds.filter { it.first.extension == "mp4" }
        assertEquals(2, videos.size)
        for ((file, _) in videos) assertEquals("ftyp", String(file.readBytes().copyOfRange(4, 8)))
        val frames = videos.map { (file, _) -> app.absentmotion.media.FrameReader(context, android.net.Uri.fromFile(file).toString()).use { it.timestamps.size } }
        assertEquals(listOf(5, 2), frames)
        val sounds = project.adds.filter { it.first.extension == "wav" }.map { it.first.readBytes() }
        assertEquals(2, sounds.size)
        assertTrue(sounds.all { it.contentEquals(wav) })
    }

    private companion object {
        @BeforeClass @JvmStatic fun native() {
            System.getProperty("am.native")?.let { runCatching { System.load(it) } }
        }
    }
}
