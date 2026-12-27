package app.absentmotion.pc

import android.content.Desk
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import app.absentmotion.effects.AddedEffectPrefix
import app.absentmotion.effects.readAddedEffects
import app.absentmotion.engine.EngineThread
import app.absentmotion.library.CommunityClient
import app.absentmotion.library.CommunityEffectContent
import app.absentmotion.library.CommunityIndex
import app.absentmotion.library.CommunityItem
import app.absentmotion.library.CommunityKind
import app.absentmotion.model.Scene
import app.absentmotion.ui.editor.LocalWide
import app.absentmotion.ui.editor.effects.AddedEffectDialogs
import app.absentmotion.ui.editor.effects.AddedEffectImport
import app.absentmotion.ui.editor.effects.ProjectEffectAnswer
import app.absentmotion.ui.home.CommunityItemSheet
import app.absentmotion.ui.home.CommunityPackBundleSheet
import app.absentmotion.ui.home.sessionIndex
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class EffectCountTest {
    private val root = File("build/effect-count-data").also { it.deleteRecursively(); it.mkdirs() }
    init { System.setProperty("am.data", root.absolutePath) }
    private val shots = File("build/ui-shots/effect-count").also { it.mkdirs() }

    private fun effect(key: String) = readAddedEffects("$key.json", """{"id":"$key","name":"Effect $key","category":"color","params":[],
        "sksl":"uniform shader image; half4 main(float2 p) { return image.eval(p); }"}""".byteInputStream(), root).single()

    private fun pack(name: String, vararg keys: String) = CommunityItem(CommunityKind.Effect, name, name.replaceFirstChar(Char::uppercase), "Mika", "A pack.",
        emptyList(), "2026-12-01", "$name.abmfx", 4096, "0".repeat(64), contents = keys.map { CommunityEffectContent(it, "Effect $it", 1) })

    private fun ComposeUiTest.shot(name: String) {
        mainClock.advanceTimeBy(1000)
        ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", File(shots, "$name.png"))
    }

    private fun ComposeUiTest.has(text: String) = onAllNodesWithText(text).fetchSemanticsNodes().size

    @Test fun theWindowSaysHowManyEffectsAreAdded() {
        val engine = EngineThread(0xff000000.toInt(), Desk.context)
        try {
            for ((name, size) in listOf("phone" to Size(390f, 844f), "desktop" to Size(1280f, 800f))) runSkikoComposeUiTest(size = size) {
                val importer = AddedEffectImport(Desk.context) { engine }
                setContent { CompositionLocalProvider(LocalWide provides (name == "desktop")) { Box(Modifier.fillMaxSize().background(Am.HomeBg)) { AddedEffectDialogs(importer, pickFile = {}) } } }
                val keys = (1..8).map { "$name$it" }
                runBlocking { importer.present(listOf(Result.success(keys.map(::effect)))) }
                waitForIdle()
                assertEquals(1, has("8 effects will be added"))
                shot("window-$name")
                runBlocking { importer.install() }
                waitForIdle()
                runBlocking { importer.present(listOf(Result.success(keys.map(::effect)))) }
                waitForIdle()
                assertEquals("adding again is not adding", 1, has("8 effects"))
                assertEquals(0, has("8 effects will be added"))
                runOnIdle { importer.dismissPreview() }
                runBlocking { importer.present(listOf(Result.success(listOf(effect("alone$name"))))) }
                waitForIdle()
                assertEquals("one effect needs no line", 0, onAllNodesWithText("will be added", substring = true).fetchSemanticsNodes().size)
                runOnIdle { importer.dismissPreview() }

                val one = pack("glow$name", "mika.${name}g1", "mika.${name}g2", "mika.${name}g3")
                val two = pack("fire$name", "mika.${name}f1", "mika.${name}f2")
                sessionIndex = CommunityIndex(listOf(one, two))
                val scene = Scene.parse("""<scene width="10" height="10" fps="30" totalTime="999"><shape id="1" startTime="0" endTime="999" s=".rect">
                    <effect id="${AddedEffectPrefix}mika.${name}g1"/><effect id="${AddedEffectPrefix}mika.${name}f1"/></shape></scene>""")
                val asked = CoroutineScope(Dispatchers.Default).launch { importer.confirmMissing(scene, name) }
                waitUntil(timeoutMillis = 30_000) { importer.projectPrompt != null }
                waitForIdle()
                assertEquals(1, has("5 effects will be added"))
                shot("project-$name")
                runOnIdle { importer.answer(ProjectEffectAnswer.Open) }
                waitUntil(timeoutMillis = 30_000) { asked.isCompleted }
            }
        } finally {
            sessionIndex = null
            engine.close()
        }
    }

    @Test fun theCommunityPagesStartWithTheNumber() {
        val one = pack("glow", "g1", "g2", "g3")
        val two = pack("fire", "f1", "f2")
        val client = CommunityClient(Desk.context.cacheDir)
        val bundle = mutableStateOf(false)
        for ((name, size) in listOf("phone" to Size(390f, 844f), "desktop" to Size(1280f, 800f))) runSkikoComposeUiTest(size = size) {
            bundle.value = false
            setContent {
                CompositionLocalProvider(LocalWide provides (name == "desktop")) {
                    if (bundle.value) CommunityPackBundleSheet("both", "Both Packs", listOf(one, two), client, null, {}, null)
                    else CommunityItemSheet(one, null, client, null, null, {}, {}, null, null)
                }
            }
            waitForIdle()
            assertEquals(1, has("3 effects"))
            shot("page-$name")
            runOnIdle { bundle.value = true }
            waitForIdle()
            assertEquals("the total stands once", 1, onAllNodesWithText("5 effects", substring = true).fetchSemanticsNodes().size)
            assertEquals(1, has("Glow (3), Fire (2)"))
            shot("bundle-$name")
        }
    }
}
