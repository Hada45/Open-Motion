package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.*
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.EditorPanel
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import app.absentmotion.model.addEffect
import app.absentmotion.model.effects
import app.absentmotion.model.withEffect
import app.absentmotion.model.withEffectProperty
import app.absentmotion.model.withKeyframeToggled
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

@OptIn(ExperimentalTestApi::class)
class DeskEffectKeysTest {
    @Test fun openingAnEffectShowsTheKeysOfItsAnimatedSetting() {
        System.setProperty("am.data", File("build/effect-keys-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val id = app.store.create(Scene.parse("""<scene width="1080" height="1920" fps="30" totalTime="3000" bgcolor="#ff202020"><shape id="7" startTime="0" endTime="3000" fillType="color" s=".rect"><transform><location value="540,960,0"/></transform><property name="size" type="vec2" value="400,400"/><fillColor value="#ffff0000"/></shape></scene>"""))
            runBlocking { app.openNow(id) }
            waitUntil(timeoutMillis = 30_000) { app.engine.effects.value.definitions.isNotEmpty() && app.engine.frame != null }
            mainClock.advanceTimeBy(1000)
            val editor = app.editor!!
            fun settle() { mainClock.advanceTimeBy(700); waitForIdle() }
            val definition = app.engine.effects.value.find("absent.splittone")!!
            val last = definition.params.last { it.kind == "float" || it.kind == "angle" }
            runOnIdle {
                editor.selectedId = 7
                editor.editSelected { it.addEffect(definition.instance()) }
                editor.editSelected { layer -> layer.withEffect(0) { it.withEffectProperty(last.id, last.type, last.missingDefault, 0f, 0f..0f).let { keyed -> keyed.copy(children = keyed.children.map { p -> if (p["name"] == last.id) p.withKeyframeToggled(0f, 0f..0f) else p }) } } }
                editor.panel = EditorPanel.Effects
                editor.effectIndex = 0
            }
            settle()
            assertEquals(PropRef.effect(0, last.id), editor.keyTarget?.ref)
            runBlocking { app.closeEditor() }
        }
    }
}
