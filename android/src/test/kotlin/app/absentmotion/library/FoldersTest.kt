package app.absentmotion.library

import app.absentmotion.model.Scene
import app.absentmotion.ui.home.ListRow
import app.absentmotion.ui.home.dateHeader
import app.absentmotion.ui.home.homeList
import app.absentmotion.ui.home.listRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class FoldersTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun scene(title: String, element: Boolean = false) =
        Scene.create(title, 100, 100, 30, 0).let { if (element) Scene(it.node.with("type", "element")) else it }

    private fun ProjectStore.add(title: String, element: Boolean = false): String = newId().also { save(it, scene(title, element)) }

    private fun Folders.named(name: String) = all.single { it.name == name }

    private fun reopened(root: File) = Folders(File(root, Folders.FILE))

    private fun ProjectStore.titles(query: String = "", assets: Boolean = false, open: Folder? = null) =
        homeList(list(includeDamaged = true), assets, query, folders.all, open).shown.map { it.title }.toSet()

    private fun ProjectStore.rows(byName: Boolean, pinned: Set<String> = emptySet(), query: String = "") = homeList(list(), false, query, folders.all, null).let { home ->
        listRows(home.shown, byName, dateHeader(Locale.ENGLISH), pinned, home.folders).mapNotNull { (it as? ListRow.Card)?.info?.title ?: (it as? ListRow.Dir)?.let { dir -> "[${dir.folder.name} ${dir.items.size}]" } }
    }

    private fun backup(root: File) = ByteArrayOutputStream().also { Backup.write(root, it, includeMedia = true) }.toByteArray()

    private fun restore(store: ProjectStore, root: File, bytes: ByteArray) = Backup.restore(store, root, ByteArrayInputStream(bytes))

    @Test fun withoutAFolderNothingIsWrittenAndTheListIsAsBefore() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val a = store.add("A")
        store.add("Logo", element = true)
        val copy = store.duplicate(a)!!
        store.folders.made(a, assets = false)
        store.delete(copy)
        store.delete(a, keep = true)
        assertTrue(store.restoreTrashed(a))
        assertTrue(store.folders.move(listOf(a), null))
        assertFalse(File(root, Folders.FILE).exists())
        assertNull(Backup.files(root, includeMedia = true).firstOrNull { it.first == Folders.FILE })
        assertEquals(setOf("A"), store.titles())
        assertEquals(setOf("Logo"), store.titles(assets = true))
        assertEquals(listOf("A"), store.rows(byName = true))
    }

    @Test fun aProjectIsInOneFolderAtMostAndStaysThereAfterARestart() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val (a, b) = listOf("A", "B").map { store.add(it) }
        assertTrue(store.folders.create("Work", assets = false, listOf(a, b)))
        assertTrue(store.folders.create("Fun", assets = false, listOf(b)))
        assertEquals(setOf(a), store.folders.named("Work").items)
        assertEquals(setOf(b), store.folders.named("Fun").items)
        store.save(a, scene("A with a new name"))
        assertEquals(store.folders.all, reopened(root).all)
        assertEquals(setOf("A with a new name"), store.titles(open = store.folders.named("Work")))
        assertEquals(emptySet<String>(), store.titles())
        assertTrue(store.folders.move(listOf(a, b), null))
        assertEquals(setOf("A with a new name", "B"), store.titles())
        assertEquals(listOf("[Fun 0]", "[Work 0]", "A with a new name", "B"), store.rows(byName = true))
    }

    @Test fun deletingAFolderKeepsWhatIsInside() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val a = store.add("A")
        store.folders.create("Work", assets = false, listOf(a))
        assertTrue(store.folders.delete(store.folders.named("Work").id))
        assertEquals(setOf("A"), store.titles())
        assertTrue(store.exists(a))
        assertEquals(emptyList<Folder>(), reopened(root).all)
    }

    @Test fun aDamagedOrMissingFileShowsEverythingAndIsPutAside() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val a = store.add("A")
        val whole = Folders.toJson(listOf(Folder("f", "Work", false, setOf(a))))
        for (broken in listOf("", "{", "[]", "{\"folders\":7}", whole.dropLast(9))) {
            val file = File(root, Folders.FILE).apply { writeText(broken) }
            val folders = Folders(file)
            assertEquals(broken, emptyList<Folder>(), folders.all)
            assertEquals(broken, File(root, Folders.FILE + ".unreadable").readText())
            assertTrue(folders.create("New", assets = false, listOf(a)))
            assertEquals(listOf("New"), reopened(root).all.map { it.name })
            file.delete()
            assertEquals(emptyList<Folder>(), reopened(root).all)
        }
        assertEquals(setOf("A"), store.titles())
    }

    @Test fun singleBadEntriesAreSkippedAndNothingIsInTwoFolders() {
        val text = """{"version":9,"later":1,"folders":[5,{"name":"No id"},{"id":"n"},{"id":"a","name":"One","items":["p1","",null,"p2"]},
            {"id":"b","name":"Two","assets":true,"items":["p2","p3"]},{"id":"a","name":"Again","items":["p4"]}]}"""
        assertEquals(listOf(Folder("a", "One", false, setOf("p1", "p2")), Folder("b", "Two", true, setOf("p3"))), Folders.parse(text).map { it.copy(items = it.items - "null") })
    }

    @Test fun aRestoredProjectGoesBackIntoItsFolderIfItIsStillThere() {
        val store = ProjectStore(tmp.newFolder())
        val (a, b) = listOf("A", "B").map { store.add(it) }
        store.folders.create("Work", assets = false, listOf(a))
        store.folders.create("Fun", assets = false, listOf(b))
        store.delete(listOf(a, b), keep = true)
        assertEquals(listOf("[Fun 0]", "[Work 0]"), store.rows(byName = true))
        store.folders.delete(store.folders.named("Fun").id)
        assertTrue(store.restoreTrashed(a) && store.restoreTrashed(b))
        assertEquals(setOf("A"), store.titles(open = store.folders.named("Work")))
        assertEquals(setOf("B"), store.titles())
        store.delete(a, keep = true)
        store.deleteNow(a)
        assertEquals(emptySet<String>(), store.folders.named("Work").items)
    }

    @Test fun aCopyAndANewProjectLandInTheRightFolder() {
        val store = ProjectStore(tmp.newFolder())
        val a = store.add("A")
        store.folders.create("Work", assets = false, listOf(a))
        val copy = store.duplicate(a)!!
        assertEquals(setOf(a, copy), store.folders.named("Work").items)
        val b = store.add("B").also { store.folders.made(it, assets = false) }
        assertEquals(setOf("B"), store.titles())
        store.folders.open = store.folders.named("Work").id
        store.folders.made(b, assets = true)
        assertEquals(setOf("B"), store.titles())
        store.folders.made(b, assets = false)
        assertEquals(setOf(a, copy, b), store.folders.named("Work").items)
        store.folders.delete(store.folders.named("Work").id)
        store.folders.made(b, assets = false)
        assertNull(store.folders.opened(assets = false))
        assertEquals(3, store.titles().size)
    }

    @Test fun assetsAndProjectsHaveTheirOwnFolders() {
        val store = ProjectStore(tmp.newFolder())
        val a = store.add("A")
        val logo = store.add("Logo", element = true)
        store.folders.create("Work", assets = false, listOf(a))
        store.folders.create("Work", assets = true, listOf(logo))
        assertEquals(2, store.folders.all.size)
        assertEquals(listOf("[Work 1]"), store.rows(byName = true))
        assertEquals(setOf("Logo"), store.titles(assets = true, open = store.folders.all.single { it.assets }))
        val info = store.list().single { it.id == logo }
        assertTrue(store.folders.of(info)!!.assets)
        store.folders.move(listOf(logo), store.folders.all.single { !it.assets }.id)
        assertNull(store.folders.of(info))
        assertEquals(setOf("Logo"), store.titles(assets = true))
    }

    @Test fun pinnedComeFirstThenFoldersByNameThenTheRest() {
        val store = ProjectStore(tmp.newFolder())
        val (a, b, c, d) = listOf("A", "B", "C", "D").map { store.add(it) }
        store.folders.create("zoo", assets = false, listOf(a))
        store.folders.create("Älter", assets = false, listOf(b))
        store.folders.create("beta", assets = false, emptyList())
        assertEquals(listOf("D", "[Älter 1]", "[beta 0]", "[zoo 1]", "C"), store.rows(byName = true, pinned = setOf(d, a)))
        store.sceneFile(c).setLastModified(System.currentTimeMillis() - 86_400_000L)
        assertEquals(listOf("[Älter 1]", "[beta 0]", "[zoo 1]", "D", "C"), store.rows(byName = false))
    }

    @Test fun searchLooksIntoEveryFolder() {
        val store = ProjectStore(tmp.newFolder())
        val (a, b) = listOf("Intro one", "Intro two").map { store.add(it) }
        store.add("Other")
        store.folders.create("Work", assets = false, listOf(a))
        store.folders.create("Intros", assets = false, listOf(b))
        assertEquals(setOf("Intro one", "Intro two"), store.titles("intro", open = store.folders.named("Work")))
        assertEquals(listOf("[Intros 1]", "Intro one", "Intro two"), store.rows(byName = true, query = "intro"))
        assertEquals("Work", store.folders.of(store.list().single { it.id == a })!!.name)
    }

    @Test fun namesAreCleanedAndTheSameNameMeansTheSameFolder() {
        val store = ProjectStore(tmp.newFolder())
        val (a, b) = listOf("A", "B").map { store.add(it) }
        assertFalse(store.folders.create(" \n ", assets = false, listOf(a)))
        assertTrue(store.folders.create(" My\nclips ", assets = false, listOf(a)))
        assertTrue(store.folders.create("my CLIPS", assets = false, listOf(b)))
        assertEquals(setOf(a, b), store.folders.named("My clips").items)
        assertFalse(store.folders.rename(store.folders.all.single().id, "\t"))
        for (name in listOf("🎬🔥 مشاريع", "עברית 2026", "👩‍👩‍👧‍👦")) {
            assertTrue(store.folders.rename(store.folders.all.single().id, name))
            assertEquals(name, store.folders.all.single().name)
        }
        val long = "x".repeat(Folders.MAX_NAME - 1) + "🎬" + "y".repeat(50)
        assertEquals("x".repeat(Folders.MAX_NAME - 1), Folders.cleanName(long))
        assertEquals(Folders.MAX_NAME, Folders.cleanName("ü".repeat(500)).length)
    }

    @Test fun aChangeThatCannotBeSavedIsNotShown() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val a = store.add("A")
        File(root, Folders.FILE + ".tmp/busy").mkdirs()
        assertFalse(store.folders.create("Work", assets = false, listOf(a)))
        assertEquals(emptyList<Folder>(), store.folders.all)
        assertEquals(setOf("A"), store.titles())
    }

    @Test fun aBackupBringsTheFoldersToAnotherDevice() {
        val oldRoot = tmp.newFolder()
        val old = ProjectStore(oldRoot)
        val (a, b, gone) = listOf("A", "B", "Gone").map { old.add(it) }
        val logo = old.add("Logo", element = true)
        old.folders.create("🎬 Work", assets = false, listOf(a, gone))
        old.folders.create("Logos", assets = true, listOf(logo))
        old.folders.create("Empty", assets = false, emptyList())
        old.delete(gone, keep = true)
        val newRoot = tmp.newFolder()
        val fresh = ProjectStore(newRoot)
        assertEquals(Backup.Restored(3, 0, 0), restore(fresh, newRoot, backup(oldRoot)))
        assertEquals(setOf("🎬 Work", "Logos", "Empty"), fresh.folders.all.map { it.name }.toSet())
        assertEquals(setOf(a), fresh.folders.named("🎬 Work").items)
        assertEquals(setOf(logo), fresh.folders.named("Logos").items)
        assertEquals(setOf("B"), fresh.titles())
        assertEquals(fresh.folders.all, reopened(newRoot).all)
        assertTrue(fresh.exists(b))
    }

    @Test fun aRestoreFillsGapsFollowsCopiesAndJoinsFoldersOfTheSameName() {
        val root = tmp.newFolder()
        val store = ProjectStore(root)
        val (same, changed, moved) = listOf("Same", "Before", "Moved").map { store.add(it) }
        store.folders.create("Work", assets = false, listOf(same, changed, moved))
        val bytes = backup(root)
        store.folders.delete(store.folders.named("Work").id)
        store.folders.create("WORK", assets = false, emptyList())
        store.folders.create("Fun", assets = false, listOf(moved))
        store.save(changed, scene("After"))
        assertEquals(Backup.Restored(added = 1, renamed = 1, skipped = 2), restore(store, root, bytes))
        val copy = store.list().single { it.title == "Before" }.id
        assertEquals(setOf("WORK", "Fun"), store.folders.all.map { it.name }.toSet())
        assertEquals(setOf(same, copy), store.folders.named("WORK").items)
        assertEquals(setOf(moved), store.folders.named("Fun").items)
        assertEquals(setOf("After"), store.titles())
    }

    @Test fun backupsWithoutFoldersOrWithDamagedOnesRestoreTheProjects() {
        val oldRoot = tmp.newFolder()
        val old = ProjectStore(oldRoot)
        old.add("A")
        old.folders.create("Work", assets = false, emptyList())
        val whole = backup(oldRoot)
        for (text in listOf(null, "{\"folders\":[", "nonsense")) {
            val bytes = ByteArrayOutputStream().also { out ->
                ZipOutputStream(out).use { zip ->
                    ZipInputStream(ByteArrayInputStream(whole)).use { input ->
                        generateSequence { input.nextEntry }.forEach { entry ->
                            val content = if (entry.name == Folders.FILE) text?.toByteArray() else input.readBytes()
                            if (content != null) { zip.putNextEntry(ZipEntry(entry.name)); zip.write(content); zip.closeEntry() }
                        }
                    }
                }
            }.toByteArray()
            val root = tmp.newFolder()
            val store = ProjectStore(root)
            val mine = store.add("Mine")
            store.folders.create("Here before", assets = false, listOf(mine))
            assertEquals(Backup.Restored(1, 0, 0), restore(store, root, bytes))
            assertEquals(setOf("A"), store.titles())
            assertEquals(listOf("Here before"), store.folders.all.map { it.name })
        }
    }
}
