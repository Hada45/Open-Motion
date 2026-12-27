package app.absentmotion.pc.mcp

import java.io.FileDescriptor
import java.io.FileOutputStream

fun runMcp() {
    val protocol = FileOutputStream(FileDescriptor.out)
    System.setOut(System.err)
    System.setProperty("java.awt.headless", "true")
    val projects = McpProjects(android.content.Desk.context)
    try {
        McpServer(McpTools(projects).all, { McpSwitch.enabled() }, app.absentmotion.desk.DeskInfo.version).serve(System.`in`, protocol)
    } finally {
        projects.finish()
    }
}

object McpSetup {
    fun command(env: Map<String, String> = System.getenv(), app: String? = System.getProperty("jpackage.app-path")): String =
        env["APPIMAGE"]?.takeIf { image -> image.isNotBlank() && env["APPDIR"]?.let { it.isNotBlank() && app?.startsWith(it) == true } == true } ?: app ?: ProcessHandle.current().info().command().orElse("AbsentMotion")

    fun snippet(command: String = command()): String = org.json.JSONObject().put("mcpServers", org.json.JSONObject().put("absentmotion",
        org.json.JSONObject().put("command", command).put("args", org.json.JSONArray().put("--mcp")))).toString(2)
}
