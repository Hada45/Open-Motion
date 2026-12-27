package app.absentmotion.pc

import app.absentmotion.library.ProjectStore
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.mediaUris
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TrashTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun picture(store: ProjectStore, id: String): Scene {
        val uri = store.mediaDir(id).apply { mkdirs() }.resolve("a.png").apply { writeText("pixels") }.toURI().toString()
        return Scene(XmlNode("scene", linkedMapOf("width" to "10", "height" to "10", "title" to "Gone"),
            listOf(XmlNode("shape", linkedMapOf("id" to "1", "fillType" to "media", "fillImage" to uri)))))
            .withMedia(MediaDeclaration(XmlNode("media", linkedMapOf("uri" to uri, "filename" to "a.png"))))
    }

    @Test fun deletedProjectsGoToTheTrashAndComeBackWithTheirPictures() {
        val store = ProjectStore(tmp.newFolder("files"))
        val id = store.newId()
        store.save(id, picture(store, id))
        store.versions.snapshot(id, picture(store, id).toXml())
        store.delete(id, keep = true)
        assertTrue(store.list().isEmpty())
        assertTrue(store.versions.list(id).isEmpty())
        assertFalse(store.mediaDir(id).resolve("a.png").exists())
        assertEquals(listOf("Gone"), store.trashed().map { it.title })
        assertTrue(store.restoreTrashed(id))
        assertEquals(listOf(id), store.list().map { it.id })
        assertEquals(1, store.versions.list(id).size)
        val uri = store.load(id)!!.node.mediaUris().single()
        assertEquals("pixels", java.io.File(java.net.URI(uri)).readText())
        assertTrue(store.trashed().isEmpty())
    }

    @Test fun aRestoredProjectIsTheNewestInTheList() {
        val files = tmp.newFolder("files")
        val store = ProjectStore(files)
        val (old, recent) = List(2) { store.newId().also { id -> store.save(id, picture(store, id)) } }
        val now = System.currentTimeMillis()
        assertTrue(files.resolve("projects/$old.xml").setLastModified(now - 90 * 86_400_000L))
        assertTrue(files.resolve("projects/$recent.xml").setLastModified(now - 60_000L))
        fun order() = app.absentmotion.ui.home.listRows(store.list(), false, java.time.format.DateTimeFormatter.ISO_DATE).filterIsInstance<app.absentmotion.ui.home.ListRow.Card>().map { it.info.id }
        assertEquals(listOf(recent, old), order())
        store.delete(old, keep = true)
        assertTrue(store.restoreTrashed(old))
        assertEquals(listOf(old, recent), order())
        assertTrue(store.list().first { it.id == old }.modified >= now - 2_000L)
    }

    @Test fun oldEntriesAreRemovedAndDeleteNowWorks() {
        val store = ProjectStore(tmp.newFolder("files"))
        val a = store.newId().also { store.save(it, picture(store, it)) }
        val b = store.newId().also { store.save(it, picture(store, it)) }
        store.delete(listOf(a, b), keep = true)
        store.deleteNow(a)
        assertEquals(listOf(b), store.trashed().map { it.id })
        store.purgeTrash(now = System.currentTimeMillis() + 29 * 86_400_000L)
        assertEquals(1, store.trashed().size)
        store.purgeTrash(now = System.currentTimeMillis() + 31 * 86_400_000L)
        assertTrue(store.trashed().isEmpty())
    }

    @Test fun filesATrashedProjectNeedsStayUntilItIsReallyGone() {
        val store = ProjectStore(tmp.newFolder("files"))
        val ai = tmp.newFolder("ai")
        fun matte(name: String) = ai.resolve(name).apply { writeText("matte") }
        fun project(file: java.io.File) = store.newId().also { store.save(it, Scene(XmlNode("scene", linkedMapOf("width" to "10", "height" to "10", "title" to file.name),
            listOf(XmlNode("shape", linkedMapOf("id" to "1", "fillType" to "media", "fillImage" to file.toURI().toString())))))) }
        val one = matte("one.png"); val two = matte("two.png")
        val a = project(one); val b = project(two)
        store.delete(a, ai, keep = true)
        store.delete(b, ai)
        assertTrue(one.exists())
        assertFalse(two.exists())
        store.deleteNow(a, ai)
        assertFalse(one.exists())
        assertTrue(store.list().isEmpty() && store.trashed().isEmpty())
    }

    @Test fun aDeletedProjectWithoutAReadableDateStaysAndCanBeRestored() {
        val files = tmp.newFolder("files")
        val store = ProjectStore(files)
        val id = store.newId().also { store.save(it, picture(store, it)) }
        store.delete(id, keep = true)
        files.resolve("trash/$id/deleted").writeText("")
        store.purgeTrash()
        assertEquals(listOf(id), store.trashed().map { it.id })
        assertTrue(store.mentions("a.png"))
        assertTrue(store.restoreTrashed(id))
        assertTrue(store.mediaDir(id).resolve("a.png").exists())
    }

    @Test fun oneOfTwoProjectsWithTheSamePictureComesBackWithIt() {
        val store = ProjectStore(tmp.newFolder("files"))
        val owner = store.newId()
        val scene = picture(store, owner)
        store.save(owner, scene)
        val guest = store.newId().also { store.save(it, scene) }
        store.delete(listOf(owner, guest), keep = true)
        assertTrue(store.restoreTrashed(guest))
        assertEquals("pixels", java.io.File(java.net.URI(store.load(guest)!!.node.mediaUris().single())).readText())
        store.deleteNow(owner)
        assertTrue(java.io.File(java.net.URI(store.load(guest)!!.node.mediaUris().single())).exists())
    }

    @Test fun plainDeleteStillRemovesEverything() {
        val files = tmp.newFolder("files")
        val store = ProjectStore(files)
        val id = store.newId().also { store.save(it, picture(store, it)) }
        store.delete(id)
        assertTrue(store.trashed().isEmpty())
        assertFalse(store.mediaDir(id).exists())
    }
}
