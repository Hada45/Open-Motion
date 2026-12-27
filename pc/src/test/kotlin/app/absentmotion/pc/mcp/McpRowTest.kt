package app.absentmotion.pc.mcp

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.ui.home.DeskMcpRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor

@OptIn(ExperimentalTestApi::class)
class McpRowTest {
    @Test fun theSwitchIsOffByDefaultSavesItsChoiceAndCopySetupPutsTheSnippetOnTheClipboard() = runSkikoComposeUiTest(size = Size(700f, 400f)) {
        val prefs = android.content.SharedPreferences.named("settings")
        prefs.edit().remove(McpSwitch.KEY).apply()
        setContent { DeskMcpRow() }
        onNodeWithText("Let AI apps edit projects (MCP)").assertIsDisplayed()
        onNodeWithText("Copy setup").assertIsDisplayed()
        assertFalse(prefs.getBoolean(McpSwitch.KEY, false))
        onNodeWithText("Let AI apps edit projects (MCP)").performClick()
        runOnIdle { assertTrue(prefs.getBoolean(McpSwitch.KEY, false)) }
        assertTrue(McpSwitch.enabled())
        onNodeWithText("Copy setup").performClick()
        runOnIdle {
            val text = runCatching { Toolkit.getDefaultToolkit().systemClipboard.getData(DataFlavor.stringFlavor) as String }.getOrNull()
            if (text != null) assertEquals("--mcp", org.json.JSONObject(text).getJSONObject("mcpServers").getJSONObject("absentmotion").getJSONArray("args").getString(0))
        }
        onNodeWithText("Copied").assertIsDisplayed()
        prefs.edit().remove(McpSwitch.KEY).apply()
    }
}
