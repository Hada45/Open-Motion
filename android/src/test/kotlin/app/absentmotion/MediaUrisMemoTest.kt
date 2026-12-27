package app.absentmotion

import app.absentmotion.model.EDIT_FLAG_MOTION_BLUR
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.imageUris
import app.absentmotion.model.mediaUris
import app.absentmotion.model.modelKey
import app.absentmotion.model.modelUris
import app.absentmotion.model.walkForEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaUrisMemoTest {
    private val xml = """<scene width="100" height="100">
        <media uri="amproj:a.mp4" filename="a.mp4" type="video/mp4" src="amproj:ignored.bin"/>
        <shape id="1" fillType="media" fillImage="amproj:one.png" fillVideo="amproj:one.mp4"/>
        <shape id="2" fillType="color" fillImage="amproj:left.png"/>
        <embedScene id="3"><scene width="100" height="100">
            <shape id="4" fillType="media" fillVideo="amproj:two.mp4"><effect id="absent.stabilizer"><stabpath uri="amproj:two.mp4" src="amproj:path.txt"/></effect></shape>
            <embedScene id="5"><scene width="100" height="100"><audio id="6" src="amproj:song.mp3"/><shape id="7" fillType="media" fillImage="amproj:one.png"/></scene></embedScene>
        </scene></embedScene>
        <shape id="8" fillType="media" fillVideo="amproj:three.mp4"><spriteFrame uri="amproj:sheet.png"/></shape>
    </scene>"""

    private fun reference(node: XmlNode): Set<String> = buildSet {
        fun walk(n: XmlNode) {
            if (n.name !in setOf("media", "facepath", "stabpath")) {
                if (n["fillType"].let { it == null || it == "media" }) {
                    n["fillImage"]?.let { add(it) }
                    n["fillVideo"]?.let { add(it) }
                }
                if (n.name == "spriteFrame") n["uri"]?.let { add(it) }
                n["src"]?.let { add(it) }
                n.children.forEach(::walk)
            }
        }
        walk(node)
    }

    private val engineXml = """<scene width="100" height="100">
        <media uri="amproj:a.mp4" filename="a.mp4" type="video/mp4"/>
        <text id="1" font="Anton" fillType="color"><content>a</content></text>
        <embedScene id="2"><scene width="100" height="100">
            <text id="3" fillType="color"><content>b</content></text>
            <model id="4" src="amproj:mesh.glb"><material index="0" picture="amproj:tex.png"/></model>
            <shape id="5" fillType="media" fillImage="amproj:pic.png"/>
        </scene></embedScene>
        <shape id="6" fillType="media" fillVideo="amproj:clip.mp4"><spriteFrame uri="amproj:sheet.png"/></shape>
        <text id="7" font="Anton" fillType="color"><content>c</content></text>
        <text id="8" font="Bangers" fillType="color"><content>d</content></text>
    </scene>"""

    @Test fun theEngineWalkListsFontsPicturesAndModelsInTreeOrderOnceEach() {
        val scan = Scene.parse(engineXml).node.walkForEngine()
        assertEquals(listOf("Anton", "", "Bangers"), scan.fonts)
        assertEquals(listOf("amproj:pic.png", "amproj:sheet.png"), scan.images.toList())
        assertEquals(1, scan.models.size)
        assertEquals(scan.images.toList(), Scene.parse(engineXml).node.imageUris().toList())
        assertEquals(scan.models.toList(), Scene.parse(engineXml).node.modelUris().toList())
        assertEquals(1, scan.media.size)
    }

    private fun every(node: XmlNode): Sequence<XmlNode> = sequenceOf(node) + node.children.asSequence().flatMap(::every)

    @Test fun everySampleSceneGivesTheSameListsAsAFreshWalk() {
        val marks = setOf("media", "facepath", "stabpath")
        fun images(n: XmlNode, out: MutableSet<String>) {
            if (n.name in marks) return
            if (n["fillType"].let { it == null || it == "media" }) n["fillImage"]?.let { out += it }
            if (n.name == "spriteFrame") n["uri"]?.let { out += it }
            n.children.forEach { images(it, out) }
        }
        fun fonts(n: XmlNode, out: MutableSet<String>) {
            if (n.name in marks) return
            if (n.name == "text") out += n["font"] ?: ""
            n.children.forEach { fonts(it, out) }
        }
        fun models(n: XmlNode, out: MutableSet<String>) {
            if (n.name == "model") n.modelKey()?.let { out += it }
            n.children.forEach { models(it, out) }
        }
        val scenes = TestData.scenes.map { Scene.parse(it.readText()).node } + TestData.root.walkTopDown().filter { it.extension == "xml" && it.parentFile.name != "scenes" }.mapNotNull { runCatching { Scene.parse(it.readText()).node }.getOrNull() }.toList()
        assertTrue(scenes.size >= 7)
        for (root in scenes) for (node in every(root)) {
            assertEquals(reference(node).toList(), node.mediaUris().toList())
            assertEquals(LinkedHashSet<String>().also { images(node, it) }.toList(), node.imageUris().toList())
            assertEquals(LinkedHashSet<String>().also { models(node, it) }.toList(), node.modelUris().toList())
            assertEquals(LinkedHashSet<String>().also { fonts(node, it) }.toList(), node.walkForEngine().fonts)
        }
    }

    @Test fun theCachedWalkGivesTheSameUrisInTheSameOrderAsAFreshWalk() {
        val scene = Scene.parse(xml)
        assertEquals(reference(scene.node).toList(), scene.node.mediaUris().toList())
        assertEquals(reference(scene.node).toList(), scene.node.mediaUris().toList())
        scene.node.children.forEach { assertEquals(reference(it).toList(), it.mediaUris().toList()) }
    }

    @Test fun anEditKeepsTheCachedUrisOfTheNodesItDidNotTouch() {
        val scene = Scene.parse(xml)
        val before = scene.node.mediaUris()
        val untouched = scene.node.children.first { it["id"] == "8" }
        val untouchedUris = untouched.mediaUris()
        val edited = scene.node.copy(children = scene.node.children.map { if (it["id"] == "1") it.copy(attrs = it.attrs + ("fillVideo" to "amproj:swapped.mp4")) else it })
        val after = edited.mediaUris()
        assertEquals(reference(edited).toList(), after.toList())
        assertNotEquals(before, after)
        assertTrue("amproj:swapped.mp4" in after && "amproj:one.mp4" !in after)
        assertSame(untouchedUris, edited.children.first { it["id"] == "8" }.mediaUris())
        assertEquals(before, scene.node.mediaUris())
    }

    @Test fun aNodeWithoutMediaAnywhereGivesAnEmptySet() {
        val node = Scene.parse("""<scene width="10" height="10"><shape id="1" fillType="color"/><embedScene id="2"><scene width="10" height="10"><shape id="3" fillType="color"/></scene></embedScene></scene>""").node
        assertTrue(node.mediaUris().isEmpty())
    }

    @Test fun motionBlurIsFoundInNestedGroupsUnlessItsEffectIsHidden() {
        fun flagged(effect: String) = Scene.parse("""<scene width="10" height="10"><embedScene id="1"><scene width="10" height="10"><shape id="2" fillType="color">$effect</shape></scene></embedScene></scene>""").node.editFlags() and EDIT_FLAG_MOTION_BLUR != 0
        assertTrue(flagged("""<effect id="absent.motionblur"/>"""))
        assertTrue(flagged("""<effect id="absent.shutterblur" hidden="false"/>"""))
        assertTrue(!flagged("""<effect id="absent.motionblur" hidden="true"/>"""))
        assertTrue(!flagged("""<effect id="absent.glow"/>"""))
        assertTrue(!flagged(""))
    }
}
