package app.absentmotion.library

import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.VideoTiming
import app.absentmotion.model.XmlNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

class ProjectStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun scene(vararg layers: XmlNode) = Scene(XmlNode("scene", linkedMapOf("width" to "100", "height" to "100", "fps" to "30"), layers.toList()))
    private fun image(uri: String) = XmlNode("shape", linkedMapOf("id" to "1", "startTime" to "0", "endTime" to "99", "fillType" to "media", "fillImage" to uri))

    @Test fun deletingAProjectDropsTheProxiesOfVideosNoOtherProjectUses() {
        fun video(id: String, uri: String) = XmlNode("shape", linkedMapOf("id" to id, "startTime" to "0", "endTime" to "99", "fillType" to "media", "fillVideo" to uri))
        val shared = "file:///videos/shared.mp4"
        val own = "file:///videos/own.mp4"
        var asked: Collection<String> = emptyList()
        var used: (String) -> Boolean = { true }
        val store = ProjectStore(tmp.newFolder()) { uris, stillUsed -> asked = uris; used = stillUsed }
        store.create(scene(video("1", shared)))
        store.delete(store.create(scene(video("1", shared), video("2", own))))
        assertEquals(setOf(shared, own), asked.toSet())
        assertTrue(used(shared))
        assertFalse(used(own))
    }

    @Test fun aLinkedFolderStaysInUseWhileAProjectOrTemplateHasAClipFromIt() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val tree = "content://com.android.externalstorage.documents/tree/primary%3AMovies"
        val clip = "$tree/document/primary%3AMovies%2Fclip.mp4"
        assertFalse(store.mentions("$tree/document/"))
        val id = store.create(scene(image(clip)))
        assertTrue(store.mentions("$tree/document/"))
        store.delete(id)
        assertFalse(store.mentions("$tree/document/"))
        File(root, "templates/t1").apply { mkdirs() }.resolve("scene.xml").writeText(scene(image(clip)).toXml())
        assertTrue(store.mentions("$tree/document/"))
    }

    @Test fun listIsServedFromTheSavedIndexUntilAProjectChanges() {
        val root = tmp.newFolder()
        val first = ProjectStore(root)
        val kept = first.create(scene().withTitle("Kept"))
        val changed = first.create(scene().withTitle("Before"))
        val gone = first.create(scene().withTitle("Gone"))
        assertEquals(setOf("Kept", "Before", "Gone"), first.list().map { it.title }.toSet())
        val file = root.resolve("projects/$kept.xml")
        val stamp = file.lastModified()
        file.writeText(file.readText().replace("Kept", "Lost"))
        file.setLastModified(stamp)
        root.resolve("projects/$changed.xml").writeText(scene().withTitle("After it changed").toXml())
        root.resolve("projects/$gone.xml").delete()
        val second = ProjectStore(root)
        assertEquals(setOf("Kept", "After it changed"), second.list().map { it.title }.toSet())
        assertFalse(org.json.JSONObject(root.resolve("projects.index").readText()).has(gone))
        root.resolve("projects.index").writeText("not json")
        assertEquals(setOf("Lost", "After it changed"), ProjectStore(root).list().map { it.title }.toSet())
    }

    @Test fun deleteKeepsFilesAnotherProjectStillUses() {
        val store = ProjectStore(tmp.newFolder())
        val a = store.create(scene())
        store.mediaDir(a).mkdirs()
        val used = store.mediaDir(a).resolve("used one.png").apply { writeText("x") }
        val unused = store.mediaDir(a).resolve("unused.png").apply { writeText("y") }
        val b = store.create(scene(image(used.toURI().toString())))
        store.delete(a)
        assertTrue(used.exists())
        assertFalse(unused.exists())
        store.delete(b)
        assertFalse(used.exists())
        assertFalse(store.mediaDir(a).exists())
    }

    @Test fun everyCopyOfAProjectGetsItsOwnName() {
        val store = ProjectStore(tmp.newFolder())
        val a = store.create(scene())
        val names = List(3) { store.load(store.duplicate(a)!!)!!.title }
        assertEquals(listOf(names[0], "${names[0]} 2", "${names[0]} 3"), names)
    }

    @Test fun mediaWrittenWithThreeSlashesIsCopiedByDuplicateAndKeptByDelete() {
        val store = ProjectStore(tmp.newFolder())
        val a = store.create(scene())
        store.mediaDir(a).mkdirs()
        val sample = store.mediaDir(a).resolve("sample picture.jpg").apply { writeText("x") }
        val wide = "file://" + sample.toURI().toString().removePrefix("file:")
        store.save(a, scene(image(wide)))
        val copy = store.duplicate(a)!!
        assertEquals(store.mediaDir(copy).resolve("sample picture.jpg").toURI().toString(), store.load(copy)!!.layers.single().node["fillImage"])
        val b = store.create(scene(image(wide)))
        store.delete(a)
        assertTrue(sample.exists())
        store.delete(b)
        assertFalse(sample.exists())
    }

    @Test fun deleteKeepsMediaOnTheClipboardWrittenWithThreeSlashes() {
        val store = ProjectStore(tmp.newFolder())
        val a = store.create(scene())
        store.mediaDir(a).mkdirs()
        val sample = store.mediaDir(a).resolve("copied.png").apply { writeText("x") }
        val wide = "file://" + sample.toURI().toString().removePrefix("file:")
        store.save(a, scene(image(wide)))
        app.absentmotion.editor.EffectClipboard.copy(listOf(XmlNode("effect", children = listOf(XmlNode("ai", linkedMapOf("original" to wide))))), setOf(0))
        try {
            store.delete(a)
            assertTrue(sample.exists())
        } finally {
            app.absentmotion.editor.EffectClipboard.copy(listOf(XmlNode("effect")), setOf(0))
        }
    }

    @Test fun deleteRemovesOnlyAiFilesThatNoProjectOrTemplateUses() {
        val root = tmp.newFolder()
        val ai = tmp.newFolder("ai")
        val store = ProjectStore(root)
        fun aiFile(name: String) = ai.resolve(name).apply { writeText("x") }
        fun uri(file: java.io.File) = "content://app.absentmotion.files/files/ai/${file.name}"
        val kept = aiFile("kept.png")
        val shared = aiFile("shared.png")
        val orphan = aiFile("orphan.wav")
        val a = store.create(scene(image(uri(kept))))
        val b = store.create(scene(image(uri(shared))))
        val c = store.create(scene(image(uri(shared))))
        store.delete(b, ai)
        assertTrue(kept.exists())
        assertTrue(shared.exists())
        assertFalse(orphan.exists())
        val later = aiFile("later.png")
        store.delete(c)
        assertTrue(later.exists())
        assertTrue(shared.exists())
        root.resolve("templates/t1").apply { mkdirs() }.resolve("scene.xml").writeText(scene(image(uri(kept))).toXml())
        store.delete(a, ai)
        assertTrue(kept.exists())
        assertFalse(shared.exists())
        assertFalse(later.exists())
        val loose = aiFile("loose.png")
        val gone = aiFile("gone.png")
        root.resolve("projects/broken.xml").writeText("<scene><shape fillImage=\"${uri(loose)}\"")
        store.delete(store.create(scene()), ai)
        assertTrue(loose.exists())
        assertFalse(gone.exists())
    }

    private fun marked(original: String, result: String) = XmlNode(
        "shape", linkedMapOf("id" to "1", "startTime" to "0", "endTime" to "99", "fillType" to "media", "fillVideo" to result),
        listOf(XmlNode("ai", linkedMapOf("type" to "smooth", "original" to original, "result" to result), listOf(XmlNode("media", linkedMapOf("uri" to original))))),
    )

    @Test fun deleteKeepsAiFilesThatAnotherProjectsMarksCanStillRestore() {
        val root = tmp.newFolder()
        val ai = tmp.newFolder("ai")
        val store = ProjectStore(root)
        fun aiFile(name: String) = ai.resolve(name).apply { writeText("x") }
        fun uri(file: java.io.File) = "content://app.absentmotion.files/files/ai/${file.name}"
        val enhanced = aiFile("enhanced.mp4")
        val smooth = aiFile("smooth.mp4")
        val orphan = aiFile("orphan.mp4")
        val a = store.create(scene(marked(uri(enhanced), uri(smooth))))
        val b = store.create(scene(marked(uri(enhanced), uri(smooth))))
        store.delete(a, ai)
        assertTrue(enhanced.exists())
        assertTrue(smooth.exists())
        assertFalse(orphan.exists())
        store.delete(b, ai)
        assertFalse(enhanced.exists())
        assertFalse(smooth.exists())
    }

    @Test fun deleteKeepsAnOriginalInTheProjectFolderThatAnotherProjectsAiMarkPointsAt() {
        val store = ProjectStore(tmp.newFolder())
        val a = store.create(scene())
        store.mediaDir(a).mkdirs()
        val original = store.mediaDir(a).resolve("clip.mp4").apply { writeText("x") }
        val other = store.mediaDir(a).resolve("other.mp4").apply { writeText("y") }
        val b = store.create(scene(marked(original.toURI().toString(), "content://app.absentmotion.files/files/ai/enhanced.mp4")))
        store.delete(a)
        assertTrue(original.exists())
        assertFalse(other.exists())
        store.delete(b)
        assertFalse(original.exists())
        assertFalse(store.mediaDir(a).exists())
    }

    @Test fun deleteKeepsOwnedMediaWhenAnotherProjectOrTemplateCannotBeRead() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val a = store.create(scene())
        store.mediaDir(a).mkdirs()
        val shared = store.mediaDir(a).resolve("shared & co.png").apply { writeText("x") }
        val b = store.create(scene(image(shared.toURI().toString())))
        root.resolve("projects/$b.xml").writeText(root.resolve("projects/$b.xml").readText().substringBefore("/>"))
        store.delete(a)
        assertTrue(shared.exists())
        root.resolve("projects/$b.xml").delete()
        val c = store.create(scene())
        store.mediaDir(c).mkdirs()
        val own = store.mediaDir(c).resolve("own.png").apply { writeText("x") }
        root.resolve("projects/unreadable.xml").mkdirs()
        store.delete(c)
        assertTrue(own.exists())
    }

    @Test fun deleteKeepsMediaThatOnlyAPreservedDamagedRecoveryMentions() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val a = store.create(scene())
        store.mediaDir(a).mkdirs()
        val kept = store.mediaDir(a).resolve("only in draft.png").apply { writeText("x") }
        val unused = store.mediaDir(a).resolve("unused.png").apply { writeText("y") }
        val b = store.create(scene())
        store.versions.keepDamaged(b, "<scene fillImage=\"${kept.toURI()}\"")
        store.delete(a)
        assertTrue(kept.exists())
        assertFalse(unused.exists())
    }

    @Test fun aDamagedFileOrAHalfWrittenTemplateDoesNotStopTheMediaCleanUp() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val a = store.create(scene())
        store.mediaDir(a).mkdirs()
        val own = store.mediaDir(a).resolve("own.png").apply { writeText("x") }
        val damaged = store.create(scene())
        root.resolve("projects/$damaged.xml").writeText("<scene")
        root.resolve("templates/t1/media").mkdirs()
        root.resolve("templates/t2").apply { mkdirs() }.resolve("scene.xml").writeText("<scene title=")
        store.delete(a)
        assertFalse(own.exists())
        assertFalse(store.mediaDir(a).exists())
    }

    @Test fun aDamagedProjectThatMentionsTheMediaKeepsIt() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val a = store.create(scene())
        store.mediaDir(a).mkdirs()
        val kept = store.mediaDir(a).resolve("kept.png").apply { writeText("x") }
        val damaged = store.create(scene())
        root.resolve("projects/$damaged.xml").writeText("<scene fillImage=\"${kept.toURI()}\"")
        store.delete(a)
        assertTrue(kept.exists())
    }

    @Test fun renamingATemplateOrPresetThatCannotBeReadFails() {
        val root = tmp.newFolder()
        val templates = TemplateStore(root.resolve("templates")) { null }
        val presets = PresetStore(root.resolve("presets"))
        for (rename in listOf({ templates.rename("t1", "x") }, { presets.rename("p1", "x") })) {
            try { rename(); fail("renamed") } catch (_: java.io.IOException) {}
        }
    }

    @Test fun deleteRemovesOwnFolderWhenNothingElseUsesIt() {
        val store = ProjectStore(tmp.newFolder())
        val a = store.create(scene())
        store.mediaDir(a).mkdirs()
        val file = store.mediaDir(a).resolve("a.png").apply { writeText("x") }
        store.delete(a)
        assertFalse(file.exists())
        assertFalse(store.mediaDir(a).exists())
    }

    @Test fun aDuplicateThatCannotCopyItsMediaLeavesNothingBehind() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val a = store.create(scene())
        store.mediaDir(a).mkdirs()
        store.mediaDir(a).resolve("a.png").writeText("x")
        val locked = store.mediaDir(a).resolve("b.png").apply { writeText("y"); setReadable(false) }
        org.junit.Assume.assumeFalse(locked.canRead())
        try {
            store.duplicate(a)
            fail("the copy should fail")
        } catch (e: java.io.IOException) {
        }
        assertEquals(listOf(a), store.list().map { it.id })
        assertEquals(listOf(a), root.resolve("media").list()!!.toList())
        assertEquals(setOf("$a.xml"), root.resolve("projects").list()!!.filter { it != "versions" }.toSet())
        locked.setReadable(true)
        val copy = store.duplicate(a)!!
        assertEquals(setOf("a.png", "b.png"), store.mediaDir(copy).list()!!.toSet())
    }

    @Test fun mediaUriLeavingTheMediaFolderIsNeverSwept() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val keep = root.resolve("fonts.txt").apply { writeText("keep") }
        val a = store.create(scene(image(root.resolve("media").toURI().toString() + "../fonts.txt")))
        store.delete(a)
        assertTrue(keep.exists())
    }

    @Test fun linkedElementInsideGroupFollowsTheOriginalAndBringsItsMedia() {
        val store = ProjectStore(tmp.newFolder())
        val element = Scene(scene().node.with("type", "element").with("title", "now"))
            .add(Layer(image("file:/new.png")), listOf(app.absentmotion.model.MediaDeclaration(XmlNode("media", mapOf("uri" to "file:/new.png", "orientation" to "90")))))
        val elementId = store.createElement(element)
        val linked = XmlNode("embedScene", linkedMapOf("id" to "2", "link" to store.linkOf(elementId)), listOf(XmlNode("scene", mapOf("title" to "old"))))
        val group = XmlNode("embedScene", linkedMapOf("id" to "3"), listOf(XmlNode("scene", mapOf("width" to "100", "height" to "100"), listOf(linked))))
        val id = store.create(scene(group))
        val loaded = store.load(id)!!
        val inner = loaded.layers.single().nested!!.layers.single().nested!!
        assertEquals("now", inner.title)
        assertEquals("90", loaded.media("file:/new.png")?.node?.get("orientation"))
    }

    @Test fun anElementLinkedInsideALinkedElementFollowsItsOriginalToo() {
        val store = ProjectStore(tmp.newFolder())
        fun element(title: String, vararg layers: XmlNode) = Scene(scene(*layers).node.with("type", "element").with("title", title))
        fun link(id: String, cached: String) = XmlNode("embedScene", linkedMapOf("id" to "2", "link" to store.linkOf(id)), listOf(XmlNode("scene", mapOf("title" to cached))))
        val c = store.createElement(element("c old"))
        val b = store.createElement(element("b", link(c, "c cached")))
        val a = store.create(scene(link(b, "b cached")))
        store.save(c, element("c new").add(Layer(image("file:/c.png")), listOf(app.absentmotion.model.MediaDeclaration(XmlNode("media", mapOf("uri" to "file:/c.png"))))))
        val loaded = store.load(a)!!
        val inner = loaded.layers.single().nested!!
        assertEquals("b", inner.title)
        assertEquals("c new", inner.layers.single().nested!!.title)
        assertTrue(loaded.media("file:/c.png") != null)
        store.save(c, element("c loop", link(a, "a cached")))
        assertEquals("a cached", store.load(a)!!.layers.single().nested!!.layers.single().nested!!.layers.single().nested!!.title)
    }

    @Test fun aTemplateThatStillUsesTheProjectsOwnMediaDoesNotReplaceTheProject() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val id = store.create(scene())
        val own = store.mediaDir(id).resolve("a.jpg").toURI().toString()
        val copied = root.resolve("templates/t1/media/1_a.jpg").toURI().toString()
        assertFalse(canReplaceProject(scene(image(copied), image(own)), store))
        assertTrue(canReplaceProject(scene(image(copied), image("content://media/external/images/media/5")), store))
        assertFalse(canReplaceProject(null, store))
    }

    @Test fun speedKeyWithoutValueIsIgnored() {
        val map = XmlNode("speedMap", children = listOf(XmlNode("kf", mapOf("t" to "0")), XmlNode("kf", mapOf("t" to "1000000", "v" to "2"))))
        val layer = Layer(XmlNode("shape", linkedMapOf("id" to "1", "startTime" to "0", "endTime" to "999"), listOf(map)))
        assertEquals(2.0, VideoTiming(layer).speed(0.0).toDouble(), 1e-6)
    }

    @Test fun listReusesParsedFieldsUntilTheFileChangesButAlwaysLooksForTheThumbnail() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val id = store.create(scene().withTitle("one"))
        assertEquals("one", store.list().single().title)
        assertEquals(null, store.list().single().thumbnail)
        store.thumbnailFile(id).writeText("png")
        assertEquals(store.thumbnailFile(id), store.list().single().thumbnail)
        val file = root.resolve("projects/$id.xml")
        val stamp = file.lastModified()
        file.writeText(file.readText().replace("title=\"one\"", "title=\"two\""))
        file.setLastModified(stamp)
        assertEquals("one", store.list().single().title)
        file.setLastModified(stamp + 2000)
        assertEquals("two", store.list().single().title)
        store.save(id, scene().withTitle("three"))
        assertEquals("three", store.list().single().title)
        store.thumbnailFile(id).delete()
        assertEquals(null, store.list().single().thumbnail)
    }

    @Test fun theListedSizeCountsTheProjectsKeptMedia() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val id = store.create(scene())
        val xml = root.resolve("projects/$id.xml").length()
        assertEquals(xml, store.list().single().sizeBytes)
        store.mediaDir(id).resolve("clips").mkdirs()
        store.mediaDir(id).resolve("clips/a.mp4").writeBytes(ByteArray(5000))
        store.mediaDir(id).resolve("b.png").writeBytes(ByteArray(300))
        assertEquals(xml + 5300, store.list().single().sizeBytes)
        assertEquals(xml + 5300, ProjectStore(root).list().single().sizeBytes)
    }

    @Test fun xmlWithoutAnElementIsRejected() {
        for (text in listOf("", "<?xml version='1.0'?>", "<!-- nothing -->")) {
            try { XmlNode.parse(text); fail("parsed '$text'") } catch (_: Exception) {}
        }
    }

    @Test fun xmlStartingWithABomImports() {
        val store = ProjectStore(tmp.newFolder())
        val xml = "\uFEFF" + scene().node.toXml()
        val report = Importer(store).import { ByteArrayInputStream(xml.toByteArray()) }.single()
        assertEquals(100, store.load(report.id)!!.width)
    }

    private fun model(uri: String) = XmlNode("model", linkedMapOf("id" to "5", "startTime" to "0", "endTime" to "99", "src" to uri))

    @Test fun deleteKeepsAModelFolderAnotherProjectStillUsesAndSweepsItWithTheLastUser() {
        val store = ProjectStore(tmp.newFolder())
        val a = store.create(scene())
        val folder = store.mediaDir(a).resolve("model-1").apply { mkdirs() }
        val gltf = folder.resolve("robot.gltf").apply { writeText("{}") }
        val bin = folder.resolve("robot.bin").apply { writeText("data") }
        val unusedFolder = store.mediaDir(a).resolve("model-10").apply { mkdirs() }.resolve("other.obj").apply { writeText("v") }
        val b = store.create(scene(model(gltf.toURI().toString())))
        store.delete(a)
        assertTrue(gltf.exists())
        assertTrue(bin.exists())
        assertFalse(unusedFolder.exists())
        store.delete(b)
        assertFalse(gltf.exists())
        assertFalse(store.mediaDir(a).exists())
    }

    @Test fun deleteKeepsMediaAndAiFilesThatOnlyVersionsOrRecoveryDraftsStillUse() {
        val root = tmp.newFolder()
        val ai = tmp.newFolder("ai")
        val store = ProjectStore(root)
        fun aiUri(file: java.io.File) = "content://app.absentmotion.files/files/ai/${file.name}"
        val a = store.create(scene())
        store.mediaDir(a).mkdirs()
        val inHistory = store.mediaDir(a).resolve("history.png").apply { writeText("x") }
        val inDraft = store.mediaDir(a).resolve("draft.png").apply { writeText("x") }
        val unused = store.mediaDir(a).resolve("unused.png").apply { writeText("x") }
        val aiHistory = ai.resolve("matte.png").apply { writeText("x") }
        val aiDraft = ai.resolve("voice.wav").apply { writeText("x") }
        val aiUnused = ai.resolve("old.png").apply { writeText("x") }
        val b = store.create(scene())
        store.versions.snapshot(b, scene(image(inHistory.toURI().toString()), image(aiUri(aiHistory))).toXml())
        val c = store.create(scene())
        Recovery(root.resolve("recovery")).write(c, scene(image(inDraft.toURI().toString()), image(aiUri(aiDraft))).toXml())
        store.delete(a, ai)
        assertTrue(inHistory.exists())
        assertTrue(inDraft.exists())
        assertFalse(unused.exists())
        assertTrue(aiHistory.exists())
        assertTrue(aiDraft.exists())
        assertFalse(aiUnused.exists())
        Recovery(root.resolve("recovery")).clear(c)
        store.delete(b, ai)
        assertFalse(inHistory.exists())
        assertFalse(inDraft.exists())
        assertFalse(store.mediaDir(a).exists())
        assertFalse(aiHistory.exists())
        assertFalse(aiDraft.exists())
    }

    @Test fun restoringOverADamagedProjectKeepsTheBrokenFileOutOfTheVersionList() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val id = store.create(scene(image("file:///a.png")))
        store.versions.snapshot(id, store.text(id)!!)
        val good = store.versions.list(id).single()
        root.resolve("projects/$id.xml").writeText("<scene width=\"100\" hei")
        store.restore(id, good)
        assertEquals(listOf(good.time), store.versions.list(id).map { it.time })
        assertEquals(1, store.versions.dir(id).listFiles { f -> f.extension == "damaged" }!!.size)
        assertTrue(store.load(id) != null)
    }

    @Test fun anIdThatWouldLeaveItsFolderIsRefusedEverywhere() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val real = store.create(scene())
        fun refused(use: () -> Any?) = try { use(); fail("accepted") } catch (_: IllegalArgumentException) {}
        for (bad in listOf("..", ".", "", "a/b", "../x", "a\\b", "x\u0000y")) {
            refused { store.mediaDir(bad) }
            refused { store.versions.dir(bad) }
        }
        for (bad in listOf("a/b", "../x", "a\\b", "x\u0000y")) {
            refused { store.thumbnailFile(bad) }
            refused { store.save(bad, "<scene/>") }
        }
        assertEquals(listOf(real), store.list().map { it.id })
        assertEquals(setOf("$real.xml"), root.resolve("projects").list()!!.toSet())
    }

    @Test fun aStrayFileNamedLikeADotSegmentIsNotAProjectAndDeletesNothing() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val real = store.create(scene())
        store.mediaDir(real).mkdirs()
        root.resolve("keep.txt").writeText("keep")
        root.resolve("projects/...xml").writeText(scene().toXml())
        root.resolve("projects/..xml").writeText(scene().toXml())
        assertEquals(listOf(real), store.list(includeDamaged = true).map { it.id })
        store.delete(real)
        assertTrue(root.resolve("keep.txt").exists())
        assertTrue(root.resolve("projects/...xml").exists())
    }

    @Test fun aMediaAddressNamingTheFolderAboveIsNotAnOwner() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        root.resolve("keep.txt").writeText("keep")
        val id = store.create(scene(image(root.resolve("media").toURI().toString() + "%2e%2e/x.png"), image(root.resolve("media").toURI().toString() + "./x.png")))
        store.delete(id)
        assertTrue(root.resolve("keep.txt").exists())
    }

    @Test fun wellFormedXmlThatIsNotAProjectIsListedAsDamagedAndNeverOpened() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val good = store.create(scene())
        val bad = listOf("<foo width=\"10\" height=\"10\"/>", "<scene title=\"No size\"/>", "<scene width=\"0\" height=\"10\"/>", "<scene width=\"10\" height=\"x\"/>")
            .map { text -> store.create(scene()).also { root.resolve("projects/$it.xml").writeText(text) } }
        assertEquals(listOf(good), store.list().map { it.id })
        val listed = store.list(includeDamaged = true).associateBy { it.id }
        for (id in bad) {
            assertTrue(id, listed.getValue(id).damaged)
            assertEquals(null, store.load(id))
        }
        assertEquals("No size", listed.getValue(bad[1]).title)
        assertFalse(listed.getValue(good).damaged)
    }

    @Test fun aDamagedVersionIsNotRestoredOverTheProject() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val id = store.create(scene().withTitle("current"))
        store.versions.snapshot(id, scene().withTitle("old").toXml())
        val version = store.versions.list(id).single()
        for (damaged in listOf("<scene width=\"100\" hei", "<notascene/>")) {
            version.file.writeText(damaged)
            try { store.restore(id, version); fail("restored $damaged") } catch (_: ProjectStore.DamagedVersion) {}
            assertEquals("current", store.load(id)!!.title)
            assertEquals(1, store.versions.list(id).size)
        }
    }

    @Test fun anAssetNamesTheProjectsThatStillFollowIt() {
        val store = ProjectStore(tmp.newFolder())
        val element = store.createElement(Scene(scene().node.with("type", "element").with("title", "Logo")))
        fun linking(title: String) = store.create(scene(XmlNode("embedScene", linkedMapOf("id" to "2", "link" to store.linkOf(element)), listOf(XmlNode("scene")))).withTitle(title))
        linking("Intro")
        linking("Outro")
        store.create(scene().withTitle("Plain"))
        assertEquals(setOf("Intro", "Outro"), store.linkedBy(element).toSet())
        assertEquals(emptyList<String>(), store.linkedBy(store.createElement(Scene(scene().node.with("type", "element")))))
    }

    @Test fun severalAssetsAreFoundInOneScanPerProject() {
        val store = ProjectStore(tmp.newFolder())
        val logo = store.createElement(Scene(scene().node.with("type", "element").with("title", "Logo")))
        val font = store.createElement(Scene(scene().node.with("type", "element").with("title", "Font")))
        fun link(id: String) = XmlNode("embedScene", linkedMapOf("id" to "2", "link" to store.linkOf(id)), listOf(XmlNode("scene")))
        store.create(scene(link(logo)).withTitle("Uses logo"))
        store.create(scene(link(font)).withTitle("Uses font"))
        store.create(scene(link(logo), link(font)).withTitle("Uses both"))
        store.create(scene().withTitle("Plain"))
        assertEquals(setOf("Uses logo", "Uses font", "Uses both"), store.linkedBy(listOf(logo, font)))
    }

    @Test fun aLinkAddedAfterTheFirstLookupIsFoundAgain() {
        val store = ProjectStore(tmp.newFolder())
        val element = store.createElement(Scene(scene().node.with("type", "element").with("title", "Logo")))
        val plain = store.create(scene().withTitle("Plain"))
        assertEquals(emptySet<String>(), store.linkedBy(listOf(element)))
        store.save(plain, scene(XmlNode("embedScene", linkedMapOf("id" to "2", "link" to store.linkOf(element)), listOf(XmlNode("scene")))).withTitle("Plain"))
        assertEquals(setOf("Plain"), store.linkedBy(listOf(element)))
    }

    @Test fun theLinkIndexSurvivesARestartAndTracksEdits() {
        val root = tmp.newFolder()
        val first = ProjectStore(root)
        val element = first.createElement(Scene(scene().node.with("type", "element").with("title", "Logo")))
        val plain = first.create(scene().withTitle("Plain"))
        assertEquals(emptySet<String>(), first.linkedBy(listOf(element)))
        assertTrue(root.resolve("links.index").isFile)
        val second = ProjectStore(root)
        first.save(plain, scene(XmlNode("embedScene", linkedMapOf("id" to "2", "link" to first.linkOf(element)), listOf(XmlNode("scene")))).withTitle("Plain"))
        assertEquals(setOf("Plain"), second.linkedBy(listOf(element)))
    }

    @Test fun anUnsavedEditDraftOfTheDeletedProjectDoesNotKeepItsMediaAlive() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val a = store.create(scene())
        store.mediaDir(a).mkdirs()
        val picture = store.mediaDir(a).resolve("a.png").apply { writeText("x") }
        val draft = scene(image(picture.toURI().toString())).toXml()
        root.resolve("recovery").apply { mkdirs() }.resolve("$a.xml").writeText(draft)
        store.delete(a)
        assertFalse(picture.exists())
        assertFalse(root.resolve("recovery/$a.xml").exists())
    }
}
