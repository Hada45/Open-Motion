package app.absentmotion.pc.mcp

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONParserConfiguration
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ToolError(message: String) : Exception(message)

class Call(val id: Any, val progress: Any?, private val notify: (JSONObject) -> Unit) {
    @Volatile var cancelled = false
    @Volatile var onCancel: (() -> Unit)? = null
    private var sent = -1

    fun cancel() { cancelled = true; onCancel?.invoke() }

    fun report(done: Float) {
        val step = (done * 20).toInt()
        if (progress == null || step <= sent) return
        sent = step
        notify(JSONObject().put("jsonrpc", "2.0").put("method", "notifications/progress")
            .put("params", JSONObject().put("progressToken", progress).put("progress", step * 5).put("total", 100)))
    }
}

class Tool(val name: String, val description: String, val schema: JSONObject, val readOnly: Boolean, val destructive: Boolean, val slow: Boolean = false, val run: (JSONObject, Call) -> JSONArray) {
    fun listed(): JSONObject = JSONObject().put("name", name).put("description", description).put("inputSchema", schema)
        .put("annotations", JSONObject().put("readOnlyHint", readOnly).put("destructiveHint", destructive).put("idempotentHint", readOnly).put("openWorldHint", false))
}

class McpServer(private val tools: List<Tool>, private val enabled: () -> Boolean, private val version: String, private val drain: Long = 600) {
    private val sequence = Executors.newSingleThreadExecutor { Thread(it, "mcp-calls").apply { isDaemon = true } }
    private val slow = Executors.newCachedThreadPool { Thread(it, "mcp-slow").apply { isDaemon = true } }
    private val running = ConcurrentHashMap<Any, Call>()
    private lateinit var out: OutputStream

    fun serve(input: InputStream, output: OutputStream) {
        out = output
        val source = input.buffered()
        while (true) {
            val line = readLine(source) ?: break
            if (line.isEmpty()) continue
            handle(line)
        }
        sequence.shutdown()
        slow.shutdown()
        sequence.awaitTermination(drain, TimeUnit.SECONDS)
        slow.awaitTermination(drain, TimeUnit.SECONDS)
    }

    private fun readLine(input: InputStream): ByteArray? {
        val buffer = ByteArrayOutputStream()
        var overflow = false
        while (true) {
            val b = input.read()
            if (b < 0) return if (buffer.size() == 0 && !overflow) null else finish(buffer, overflow)
            if (b == '\n'.code) return finish(buffer, overflow)
            if (buffer.size() < LINE_LIMIT) buffer.write(b) else overflow = true
        }
    }

    private fun finish(buffer: ByteArrayOutputStream, overflow: Boolean): ByteArray {
        if (!overflow) return buffer.toByteArray().let { if (it.lastOrNull() == '\r'.code.toByte()) it.copyOf(it.size - 1) else it }
        fail(JSONObject.NULL, -32600, "The message is longer than 4 MB.")
        return ByteArray(0)
    }

    private fun send(message: JSONObject) {
        val bytes = (message.toString() + "\n").toByteArray(Charsets.UTF_8)
        synchronized(this) { out.write(bytes); out.flush() }
    }

    private fun fail(id: Any, code: Int, text: String) =
        send(JSONObject().put("jsonrpc", "2.0").put("id", id).put("error", JSONObject().put("code", code).put("message", text)))

    private fun reply(id: Any, result: JSONObject) = send(JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result))

    private fun handle(line: ByteArray) {
        val message = try {
            JSONObject(String(line, Charsets.UTF_8), JSONParserConfiguration().withStrictMode(true))
        } catch (e: Exception) {
            return fail(JSONObject.NULL, if (line.firstOrNull() == '['.code.toByte()) -32600 else -32700, if (line.firstOrNull() == '['.code.toByte()) "Batches are not supported." else "The message is not valid JSON.")
        }
        val method = message.opt("method") as? String
        val id = message.opt("id")
        val params = message.optJSONObject("params") ?: JSONObject()
        if (id != null && id !is String && id !is Number) return fail(JSONObject.NULL, -32600, "The id must be a string or a number.")
        if (method == null) {
            if (id != null && !message.has("result") && !message.has("error")) fail(id, -32600, "The message has no method.")
            return
        }
        if (id == null) {
            if (method == "notifications/cancelled") params.opt("requestId")?.let { running[it]?.cancel() }
            return
        }
        when (method) {
            "initialize" -> reply(id, initialize(params))
            "ping" -> reply(id, JSONObject())
            "tools/list" -> reply(id, JSONObject().put("tools", JSONArray(if (enabled()) tools.map(Tool::listed) else emptyList<JSONObject>())))
            "tools/call" -> call(id, params)
            else -> fail(id, -32601, "Unknown method: $method")
        }
    }

    private fun initialize(params: JSONObject): JSONObject {
        val asked = params.optString("protocolVersion")
        return JSONObject().put("protocolVersion", if (asked in VERSIONS) asked else VERSIONS.last())
            .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false)))
            .put("serverInfo", JSONObject().put("name", "absentmotion").put("version", version))
            .put("instructions", "Edit AbsentMotion projects. Times are in milliseconds, positions in project pixels. Projects open in the AbsentMotion window cannot be edited.")
    }

    private fun call(id: Any, params: JSONObject) {
        val name = params.opt("name") as? String ?: return fail(id, -32602, "The tool name is missing.")
        val arguments = if (params.has("arguments")) params.optJSONObject("arguments") ?: return fail(id, -32602, "The arguments must be an object.") else JSONObject()
        val token = params.optJSONObject("_meta")?.opt("progressToken")
        val tool = tools.firstOrNull { it.name == name } ?: return fail(id, -32602, "Unknown tool: $name")
        val call = Call(id, token, ::send)
        running[id] = call
        (if (tool.slow) slow else sequence).execute {
            try {
                if (!call.cancelled) {
                    val result = outcome(tool, arguments, call)
                    if (!call.cancelled) reply(id, result)
                }
            } finally {
                running.remove(id)
            }
        }
    }

    private fun outcome(tool: Tool, arguments: JSONObject, call: Call): JSONObject = try {
        if (!enabled()) throw ToolError(OFF)
        check(tool.schema, arguments, "")
        JSONObject().put("content", tool.run(arguments, call)).put("isError", false)
    } catch (e: ToolError) {
        failure(e.message.orEmpty())
    } catch (e: OutOfMemoryError) {
        failure("The computer ran out of memory.")
    } catch (e: Throwable) {
        System.err.println("mcp ${tool.name}: $e")
        failure("The tool failed: ${e.message ?: e.javaClass.simpleName}")
    }

    private fun failure(text: String) = JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", text))).put("isError", true)

    companion object {
        const val LINE_LIMIT = 4 shl 20
        val VERSIONS = listOf("2024-11-05", "2025-03-26", "2025-06-18")
        const val OFF = "AI app access is switched off. In AbsentMotion open Settings, then Playback, and turn on \"Let AI apps edit projects (MCP)\"."

        fun check(schema: JSONObject, value: Any?, at: String) {
            val label = at.ifEmpty { "arguments" }
            val types = schema.opt("type").let { if (it is JSONArray) List(it.length()) { i -> it.getString(i) } else listOf(it as String) }
            fun matches(type: String) = when (type) {
                "string" -> value is String
                "boolean" -> value is Boolean
                "integer" -> value is Number && value.toDouble().let { it.isFinite() && it == Math.floor(it) }
                "number" -> value is Number && value.toDouble().isFinite()
                "array" -> value is JSONArray
                else -> value is JSONObject
            }
            if (types.none(::matches)) throw ToolError("$label must be ${types.joinToString(" or ")}.")
            if (value is Number) {
                if (schema.has("minimum") && value.toDouble() < schema.getDouble("minimum")) throw ToolError("$label must be at least ${schema.get("minimum")}.")
                if (schema.has("maximum") && value.toDouble() > schema.getDouble("maximum")) throw ToolError("$label must be at most ${schema.get("maximum")}.")
            }
            if (value is String) {
                if (value.length > schema.optInt("maxLength", 4000)) throw ToolError("$label is too long.")
                schema.optJSONArray("enum")?.let { options -> if (options.toList().none { it == value }) throw ToolError("$label must be one of ${options.toList().joinToString(", ")}.") }
                schema.optString("pattern").takeIf { it.isNotEmpty() }?.let { if (!Regex(it).matches(value)) throw ToolError("$label is not in the expected form.") }
            }
            if (value is JSONArray) {
                if (value.length() < schema.optInt("minItems", 0) || value.length() > schema.optInt("maxItems", 1000)) throw ToolError("$label must have ${if (schema.has("minItems") && schema.optInt("minItems") == schema.optInt("maxItems")) "${schema.optInt("minItems")}" else "a different number of"} items.")
                schema.optJSONObject("items")?.let { item -> for (i in 0 until value.length()) check(item, value.get(i), "$label[$i]") }
            }
            if (value is JSONObject) {
                val properties = schema.optJSONObject("properties") ?: JSONObject()
                if (schema.opt("additionalProperties") == false) for (key in value.keys()) if (!properties.has(key)) throw ToolError("Unknown argument: $key.")
                schema.optJSONArray("required")?.let { required -> for (i in 0 until required.length()) if (!value.has(required.getString(i))) throw ToolError("Missing argument: ${required.getString(i)}.") }
                for (key in value.keys()) properties.optJSONObject(key)?.let { check(it, value.get(key), if (at.isEmpty()) key else "$at.$key") }
            }
        }
    }
}
