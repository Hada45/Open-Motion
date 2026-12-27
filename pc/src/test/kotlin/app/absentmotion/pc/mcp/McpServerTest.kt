package app.absentmotion.pc.mcp

import org.json.JSONArray
import org.json.JSONObject
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.io.path.createTempDirectory

class McpServerTest {
    class Client(tools: List<Tool>, enabled: () -> Boolean) {
        private val toServer = PipedOutputStream()
        private val fromServer = PipedOutputStream()
        private val replies = BufferedReader(InputStreamReader(PipedInputStream(fromServer, 1 shl 20)))
        private val serverIn = PipedInputStream(toServer, 1 shl 16)
        private val server = Thread { McpServer(tools, enabled, "test", drain = 120).serve(serverIn, fromServer); fromServer.close() }.apply { isDaemon = true; start() }
        private var next = 1
        val lines = ArrayList<String>()

        fun raw(text: String) { toServer.write((text + "\n").toByteArray()); toServer.flush() }

        fun read(): JSONObject = (replies.readLine() ?: error("The server closed")).also { lines += it }.let { JSONObject(it) }

        fun request(method: String, params: JSONObject = JSONObject()): JSONObject {
            val id = next++
            raw(JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params).toString())
            while (true) { val reply = read(); if (reply.opt("id") == id) return reply }
        }

        fun call(name: String, args: JSONObject = JSONObject()): JSONObject = request("tools/call", JSONObject().put("name", name).put("arguments", args)).getJSONObject("result")

        fun data(name: String, args: JSONObject = JSONObject()): JSONObject = call(name, args).also { assertFalse(it.toString(), it.getBoolean("isError")) }.getJSONArray("content").getJSONObject(0).getString("text").let { JSONObject(it) }

        fun array(name: String, args: JSONObject = JSONObject()): JSONArray = call(name, args).also { assertFalse(it.toString(), it.getBoolean("isError")) }.getJSONArray("content").getJSONObject(0).getString("text").let { JSONArray(it) }

        fun failure(name: String, args: JSONObject): String = call(name, args).also { assertTrue(it.toString(), it.getBoolean("isError")) }.getJSONArray("content").getJSONObject(0).getString("text")

        fun close() { toServer.close(); server.join(60_000) }
    }

    private fun client() = Client(tools, { McpSwitch.enabled(data) })

    @Test fun initializeAnswersWithTheClientsVersionOrTheNewest() {
        val c = client()
        assertEquals("2024-11-05", c.request("initialize", JSONObject().put("protocolVersion", "2024-11-05")).getJSONObject("result").getString("protocolVersion"))
        assertEquals("2025-03-26", c.request("initialize", JSONObject().put("protocolVersion", "2025-03-26")).getJSONObject("result").getString("protocolVersion"))
        assertEquals("2025-06-18", c.request("initialize", JSONObject().put("protocolVersion", "2099-01-01")).getJSONObject("result").getString("protocolVersion"))
        c.raw("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
        assertEquals(JSONObject().toString(), c.request("ping").getJSONObject("result").toString())
        assertEquals(-32601, c.request("nothing/here").getJSONObject("error").getInt("code"))
        c.close()
    }

    @Test fun theToolListHasExactlyTheDocumentedToolsWithStrictSchemas() {
        val c = client()
        val list = c.request("tools/list").getJSONObject("result").getJSONArray("tools")
        val names = List(list.length()) { list.getJSONObject(it).getString("name") }
        assertEquals(listOf("list_projects", "get_project", "create_project", "get_layer", "add_layer", "set_layer", "delete_layer", "duplicate_layer", "split_layer", "set_keyframe", "delete_keyframes",
            "list_effects", "describe_effect", "add_effect", "set_effect", "remove_effect", "render_frame", "undo", "add_marker", "export_video"), names)
        for (i in 0 until list.length()) {
            val tool = list.getJSONObject(i)
            assertEquals(false, tool.getJSONObject("inputSchema").getBoolean("additionalProperties"))
            assertTrue(tool.getString("description").length in 10..220)
            val hints = tool.getJSONObject("annotations")
            assertFalse(tool.getString("name"), hints.getBoolean("readOnlyHint") && hints.getBoolean("destructiveHint"))
        }
        val hints = (0 until list.length()).associate { list.getJSONObject(it).getString("name") to list.getJSONObject(it).getJSONObject("annotations") }
        assertTrue(hints.getValue("render_frame").getBoolean("readOnlyHint"))
        assertTrue(hints.getValue("delete_layer").getBoolean("destructiveHint"))
        assertFalse(hints.getValue("add_layer").getBoolean("readOnlyHint"))
        c.close()
    }

    @Test fun whenSwitchedOffTheListIsEmptyAndEveryCallSaysWhereToSwitchItOn() {
        val c = Client(tools, { false })
        assertEquals("2025-06-18", c.request("initialize", JSONObject().put("protocolVersion", "2025-06-18")).getJSONObject("result").getString("protocolVersion"))
        assertEquals(0, c.request("tools/list").getJSONObject("result").getJSONArray("tools").length())
        val said = c.failure("list_projects", JSONObject())
        assertTrue(said, said.contains("Playback") && said.contains("Let AI apps edit projects (MCP)"))
        c.close()
    }

    @Test fun theSwitchIsReadFromTheSettingsFileEachTime() {
        val file = data.resolve("prefs/settings.properties")
        file.writeText("mcpEnabled=false\n")
        assertFalse(McpSwitch.enabled(data))
        file.writeText("mcpEnabled=true\n")
        assertTrue(McpSwitch.enabled(data))
    }

    @Test fun badInputGetsPlainErrorsAndTheServerKeepsWorking() {
        val c = client()
        c.raw("this is not json")
        assertEquals(-32700, c.read().getJSONObject("error").getInt("code"))
        c.raw("""[{"jsonrpc":"2.0","id":1,"method":"ping"}]""")
        assertEquals(-32600, c.read().getJSONObject("error").getInt("code"))
        c.raw("a".repeat((4 shl 20) + 10))
        assertEquals(-32600, c.read().getJSONObject("error").getInt("code"))
        assertEquals(-32602, c.request("tools/call", JSONObject().put("name", "format_disk")).getJSONObject("error").getInt("code"))
        assertTrue(c.failure("get_project", JSONObject().put("project", 5)).contains("must be string"))
        assertTrue(c.failure("get_project", JSONObject()).contains("Missing argument: project"))
        assertTrue(c.failure("get_project", JSONObject().put("project", "p1").put("extra", 1)).contains("Unknown argument: extra"))
        assertTrue(c.failure("get_project", JSONObject().put("project", "../../etc")).contains("not in the expected form"))
        assertTrue(c.failure("get_project", JSONObject().put("project", "p404")).contains("There is no project"))
        assertTrue(c.failure("create_project", JSONObject().put("title", "x").put("width", 1e12)).contains("at most"))
        assertTrue(c.failure("create_project", JSONObject().put("title", "x").put("width", 12.5)).contains("must be integer"))
        c.request("ping")
        c.close()
        c.lines.forEach { assertEquals("2.0", JSONObject(it).getString("jsonrpc")) }
    }

    @Test fun editingATextLayerWithKeyframesEffectsAndUndoWorksAndRendersAPicture() {
        val c = client()
        val id = c.data("create_project", JSONObject().put("title", "Test one").put("width", 640).put("height", 360).put("fps", 30).put("duration", 3).put("background", "#102030")).getString("id")
        assertTrue(c.array("list_projects").length() > 0)
        val added = c.data("add_layer", JSONObject().put("project", id).put("kind", "text").put("text", "Hello").put("font_size", 120).put("color", "#ffffff")).getJSONArray("layers").getLong(0)
        c.data("set_keyframe", JSONObject().put("project", id).put("layer", added).put("property", "opacity").put("time", 0).put("value", 0))
        c.data("set_keyframe", JSONObject().put("project", id).put("layer", added).put("property", "opacity").put("time", 1000).put("value", 1).put("easing", "ease_out"))
        val layer = c.data("get_layer", JSONObject().put("project", id).put("layer", added))
        assertEquals(2, layer.getJSONObject("transform").getJSONObject("opacity").getJSONArray("keyframes").length())
        assertEquals("Hello", layer.getString("text"))
        val effect = c.array("list_effects", JSONObject().put("search", "blur"))
        assertTrue(effect.length() > 0)
        val effectId = effect.getJSONObject(0).getString("id")
        val settings = c.data("describe_effect", JSONObject().put("effect", effectId)).getJSONArray("settings")
        assertTrue(settings.length() > 0)
        c.data("add_effect", JSONObject().put("project", id).put("layer", added).put("effect", effectId))
        assertEquals(1, c.data("get_layer", JSONObject().put("project", id).put("layer", added)).getJSONArray("effects").length())
        val reply = c.call("render_frame", JSONObject().put("project", id).put("time", 2000).put("max_side", 320))
        val image = reply.getJSONArray("content").getJSONObject(0)
        assertEquals("image", image.getString("type"))
        val picture = ImageIO.read(Base64.getDecoder().decode(image.getString("data")).inputStream())
        assertEquals(320, picture.width)
        val background = picture.getRGB(0, 0)
        var different = 0
        for (y in 0 until picture.height) for (x in 0 until picture.width) if (picture.getRGB(x, y) != background) different++
        assertTrue("the frame is blank", different > 200)
        c.data("undo", JSONObject().put("project", id))
        assertEquals(0, c.data("get_layer", JSONObject().put("project", id).put("layer", added)).getJSONArray("effects").length())
        repeat(3) { c.data("undo", JSONObject().put("project", id)) }
        assertTrue(c.failure("undo", JSONObject().put("project", id)).contains("nothing to undo"))
        assertEquals(0, c.data("get_project", JSONObject().put("project", id)).getJSONArray("layers").length())
        c.close()
    }

    @Test fun layerToolsSplitDuplicateParentOrderAndDelete() {
        val c = client()
        val id = c.data("create_project", JSONObject().put("title", "Layers").put("width", 400).put("height", 400).put("fps", 30)).getString("id")
        val shape = c.data("add_layer", JSONObject().put("project", id).put("kind", "shape").put("shape", "Circle").put("size", JSONArray(listOf(100, 100))).put("end", 4000)).getJSONArray("layers").getLong(0)
        val nul = c.data("add_layer", JSONObject().put("project", id).put("kind", "null").put("end", 4000)).getJSONArray("layers").getLong(0)
        c.data("set_layer", JSONObject().put("project", id).put("layer", shape).put("parent", nul).put("position", JSONArray(listOf(50, 60))).put("rotation", 30).put("hidden", true).put("name", "Dot"))
        val info = c.data("get_layer", JSONObject().put("project", id).put("layer", shape))
        assertEquals(nul, info.getLong("parent"))
        assertEquals("Dot", info.getString("name"))
        assertTrue(info.getBoolean("hidden"))
        assertTrue(c.failure("set_layer", JSONObject().put("project", id).put("layer", nul).put("parent", shape)).isNotEmpty())
        val second = c.data("split_layer", JSONObject().put("project", id).put("layer", nul).put("time", 2000)).getLong("layer")
        assertNotEquals(0L, second)
        val copy = c.data("duplicate_layer", JSONObject().put("project", id).put("layer", second)).getLong("layer")
        c.data("set_layer", JSONObject().put("project", id).put("layer", copy).put("order", 0))
        val layers = c.data("get_project", JSONObject().put("project", id)).getJSONArray("layers")
        assertEquals(copy, layers.getJSONObject(0).getLong("id"))
        assertEquals(4, layers.length())
        assertTrue(c.failure("split_layer", JSONObject().put("project", id).put("layer", nul).put("time", 9000)).contains("cannot be cut"))
        c.data("delete_layer", JSONObject().put("project", id).put("layer", copy))
        assertEquals(3, c.data("get_project", JSONObject().put("project", id)).getJSONArray("layers").length())
        assertTrue(c.data("add_marker", JSONObject().put("project", id).put("time", 1000)).getBoolean("added"))
        assertTrue(c.failure("get_layer", JSONObject().put("project", id).put("layer", 99)).contains("no layer"))
        val many = c.data("add_layer", JSONObject().put("project", id).put("kind", "null").put("count", 500)).getJSONArray("layers")
        assertEquals(500, many.length())
        assertTrue(c.failure("add_layer", JSONObject().put("project", id).put("kind", "null").put("count", 501)).contains("at most"))
        c.close()
    }

    @Test fun aPathThatDoesNotExistOrIsNotAllowedIsRefused() {
        val c = client()
        val id = c.data("create_project", JSONObject().put("title", "Media").put("width", 400).put("height", 400).put("fps", 30)).getString("id")
        assertTrue(c.failure("add_layer", JSONObject().put("project", id).put("kind", "image").put("path", File(data, "missing.png").path)).contains("no file"))
        assertTrue(c.failure("add_layer", JSONObject().put("project", id).put("kind", "image").put("path", "relative.png")).contains("full path"))
        val text = File(data, "secret.txt").also { it.writeText("x") }
        assertTrue(c.failure("add_layer", JSONObject().put("project", id).put("kind", "image").put("path", text.path)).contains("cannot be added"))
        assertTrue(c.failure("add_layer", JSONObject().put("project", id).put("kind", "image")).contains("path is needed"))
        val picture = File(data, "dot.png").also { javax.imageio.ImageIO.write(java.awt.image.BufferedImage(40, 20, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", it) }
        val layer = c.data("add_layer", JSONObject().put("project", id).put("kind", "image").put("path", picture.path)).getJSONArray("layers").getLong(0)
        val uri = c.data("get_layer", JSONObject().put("project", id).put("layer", layer)).getJSONObject("properties")
        assertTrue(uri.has("size"))
        assertTrue(File(data, "files/media/$id").listFiles().orEmpty().isNotEmpty())
        c.close()
    }

    @Test fun aProjectOpenInTheWindowCannotBeEditedButCanBeRead() {
        val c = client()
        val id = c.data("create_project", JSONObject().put("title", "Locked").put("width", 400).put("height", 400).put("fps", 30)).getString("id")
        val other = ProcessHandle.current().parent().get().pid()
        data.resolve("open-projects").mkdirs()
        data.resolve("open-projects/$id").writeText("$other\n")
        assertEquals("This project is open in AbsentMotion. Close it first.", c.failure("add_layer", JSONObject().put("project", id).put("kind", "null")))
        assertEquals("This project is open in AbsentMotion. Close it first.", c.failure("undo", JSONObject().put("project", id)))
        assertEquals(id, c.data("get_project", JSONObject().put("project", id)).getString("id"))
        assertFalse(c.call("render_frame", JSONObject().put("project", id).put("time", 0).put("max_side", 64)).getBoolean("isError"))
        data.resolve("open-projects/$id").writeText("999999999\n")
        c.data("add_layer", JSONObject().put("project", id).put("kind", "null"))
        McpLocks.hold(id, data)
        assertFalse(McpLocks.openElsewhere(id, data))
        McpLocks.hold(null, data)
        assertFalse(data.resolve("open-projects/$id").exists())
        c.close()
    }

    @Test fun theRealAppStartedWithMcpOpensNoWindowAndTalksOnlyJsonOnStdout() {
        val folder = createTempDirectory("mcp-real").toFile()
        folder.resolve("prefs").mkdirs()
        folder.resolve("prefs/settings.properties").writeText("mcpEnabled=true\n")
        val javaBin = File(System.getProperty("java.home"), "bin/java").path
        val flags = System.getProperties().stringPropertyNames().filter { it.startsWith("am.") || it == "skiko.data.path" }.filter { it != "am.data" }.map { "-D$it=${System.getProperty(it)}" }
        val process = ProcessBuilder(listOf(javaBin, "-Dam.data=${folder.path}") + flags + listOf("-cp", System.getProperty("java.class.path"), "app.absentmotion.pc.MainKt", "--mcp")).redirectError(ProcessBuilder.Redirect.to(folder.resolve("err.txt"))).start()
        process.outputStream.bufferedWriter().use { w ->
            w.write("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18"}}""" + "\n")
            w.write("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""" + "\n")
            w.write("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"list_projects","arguments":{}}}""" + "\n")
        }
        val out = process.inputStream.bufferedReader().readLines()
        assertTrue(process.waitFor(60, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(0, process.exitValue())
        assertEquals(3, out.size)
        out.forEach { assertEquals("2.0", JSONObject(it).getString("jsonrpc")) }
        assertEquals(20, JSONObject(out[1]).getJSONObject("result").getJSONArray("tools").length())
        assertFalse(folder.resolve("err.txt").readText().contains("HeadlessException"))
    }

    @Test fun theSetupTextNamesTheProgramAndTheMcpArgument() {
        val setup = JSONObject(McpSetup.snippet("/Apps/AbsentMotion"))
        val server = setup.getJSONObject("mcpServers").getJSONObject("absentmotion")
        assertEquals("/Apps/AbsentMotion", server.getString("command"))
        assertEquals(listOf("--mcp"), server.getJSONArray("args").toList())
    }

    @Test fun theSetupTextOfAnAppImageNamesTheFileThatStays() {
        val mount = mapOf("APPIMAGE" to "/home/me/AbsentMotion.AppImage", "APPDIR" to "/tmp/.mount_Abs1")
        assertEquals("/home/me/AbsentMotion.AppImage", McpSetup.command(mount, "/tmp/.mount_Abs1/usr/bin/AbsentMotion"))
        assertEquals("/opt/absentmotion/AbsentMotion", McpSetup.command(mount, "/opt/absentmotion/AbsentMotion"))
        assertEquals("/opt/absentmotion/AbsentMotion", McpSetup.command(emptyMap(), "/opt/absentmotion/AbsentMotion"))
    }

    @Test fun anExportWritesAVideoIntoTheExportFolderAndPingStillAnswersWhileItRuns() {
        val folder = createTempDirectory("mcp-export").toFile()
        System.setProperty("am.exports", folder.path)
        try {
            val c = client()
            val id = c.data("create_project", JSONObject().put("title", "Export me").put("width", 320).put("height", 180).put("fps", 30)).getString("id")
            assertTrue(c.failure("export_video", JSONObject().put("project", id)).contains("empty"))
            c.data("add_layer", JSONObject().put("project", id).put("kind", "shape").put("shape", "Circle").put("end", 1000).put("color", "#ff0000"))
            assertTrue(c.failure("export_video", JSONObject().put("project", id).put("resolution", 77)).contains("resolution must be"))
            val exportId = 9001
            c.raw(JSONObject().put("jsonrpc", "2.0").put("id", exportId).put("method", "tools/call").put("params", JSONObject().put("name", "export_video").put("arguments", JSONObject().put("project", id).put("resolution", 180).put("name", "mcp-out"))).toString())
            assertEquals(JSONObject().toString(), c.request("ping").getJSONObject("result").toString())
            var reply = c.read()
            while (reply.opt("id") != exportId) reply = c.read()
            val result = reply.getJSONObject("result")
            assertFalse(result.toString(), result.getBoolean("isError"))
            val path = File(JSONObject(result.getJSONArray("content").getJSONObject(0).getString("text")).getString("path"))
            assertTrue(path.path, path.isFile && path.length() > 1000 && path.canonicalPath.startsWith(folder.canonicalPath))
            c.close()
        } finally {
            System.clearProperty("am.exports")
        }
    }

    companion object {
        private lateinit var data: File
        private lateinit var projects: McpProjects
        private lateinit var tools: List<Tool>
        private var before: String? = null

        @BeforeClass @JvmStatic fun start() {
            before = System.getProperty("am.data")
            data = createTempDirectory("mcp-test").toFile()
            System.setProperty("am.data", data.path)
            data.resolve("prefs").mkdirs()
            data.resolve("prefs/settings.properties").writeText("mcpEnabled=true\n")
            projects = McpProjects(android.content.Desk.context, thumbnails = false)
            tools = McpTools(projects).all
        }

        @AfterClass @JvmStatic fun stop() {
            projects.finish()
            if (before == null) System.clearProperty("am.data") else System.setProperty("am.data", before!!)
            data.deleteRecursively()
        }
    }
}
