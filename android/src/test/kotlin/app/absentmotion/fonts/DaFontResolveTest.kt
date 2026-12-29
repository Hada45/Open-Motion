package app.absentmotion.fonts

import app.absentmotion.TestData
import app.absentmotion.library.Importer
import app.absentmotion.library.ProjectStore
import app.absentmotion.model.Scene
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DaFontResolveTest {
    @get:Rule val tmp = TemporaryFolder()

    private val realFont = File(TestData.project, "shared/assets/fonts/AbrilFatface/AbrilFatface-Regular.ttf").readBytes()

    private fun makeZip(vararg files: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().apply {
        ZipOutputStream(this).use { zip ->
            for ((name, bytes) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }.toByteArray()

    @Test fun buildsProgressiveSearchQueriesAndRejectsShortNames() {
        assertEquals(listOf("RACE1 Brannt NCV", "RACE1 Brannt"), daFontQueries("RACE1 Brannt NCV.ttf"))
        assertEquals(listOf("Coolvetica Rg", "Coolvetica"), daFontQueries("Coolvetica Rg.otf"))
        assertEquals(listOf("Akira Expanded Demo", "Akira Expanded", "Akira"), daFontQueries("Akira Expanded Demo.otf"))
        assertTrue(daFontQueries("a.ttf").isEmpty())
    }

    @Test fun ranksExactAndBaseMatchesAndRejectsUnrelatedItems() {
        val items = listOf(
            DaFontItem("Unrelated Font", "X", "Free", "unrelated_font", null),
            DaFontItem("Race1 Brannt Plus", "The Fontry", "Personal", "race1_brannt_plus", null),
            DaFontItem("Race1 Brannt NCV", "The Fontry", "Personal", "race1_brannt_ncv", null),
        )
        assertEquals(listOf("race1_brannt_ncv", "race1_brannt_plus"), daFontCandidates("RACE1 Brannt NCV.ttf", items).map { it.slug })

        val akira = listOf(
            DaFontItem("Akira Jimbo", "A", "Free", "akira_jimbo", null),
            DaFontItem("Akira Expanded", "B", "Demo", "akira_expanded", null),
            DaFontItem("Other Display", "C", "Free", "other_display", null),
        )
        assertEquals("akira_expanded", daFontCandidates("Akira Expanded Demo.otf", akira).first().slug)
        assertTrue(daFontCandidates("RACE1 Brannt NCV.ttf", listOf(DaFontItem("Comic Sans", "X", "Free", "comic_sans", null))).isEmpty())
    }

    @Test fun picksExactLeafEntryBeforeOtfOrVariants() {
        val entries = listOf(
            "RACE1 Brannt Plus NCV.ttf" to byteArrayOf(1),
            "RACE1 Brannt NCV.otf" to byteArrayOf(2),
            "RACE1 Brannt NCV.ttf" to byteArrayOf(3),
        )
        assertEquals("RACE1 Brannt NCV.ttf", pickDaFontEntry("RACE1 Brannt NCV.ttf", entries)?.first)
        assertEquals("RACE1 Brannt NCV.otf", pickDaFontEntry("RACE1 Brannt NCV.ttf", entries.dropLast(1))?.first)
        assertNull(pickDaFontEntry("RACE1 Brannt NCV.ttf", listOf("Completely Different.ttf" to byteArrayOf(9))))
    }

    @Test fun resolvesAndInstallsZipEntryThroughImporter() = runBlocking {
        val zipBytes = makeZip(
            "PersonalUseEULA.txt" to "license".toByteArray(),
            "RACE1 Brannt NCV.otf" to realFont,
            "RACE1 Brannt NCV.ttf" to realFont,
        )
        val importedDir = tmp.newFolder("fonts")
        var installedName: String? = null
        val resolved = resolveDaFont(
            fileName = "RACE1 Brannt NCV.ttf",
            install = { name, bytes ->
                installedName = name
                File(importedDir, name).writeBytes(bytes)
                "imported?name=$name"
            },
            search = { DaFontPage(listOf(DaFontItem("Race1 Brannt NCV", "The Fontry", "Personal", "race1_brannt_ncv", null)), false) },
            download = { slug -> if (slug == "race1_brannt_ncv") zipBytes else null },
        )
        assertEquals("RACE1 Brannt NCV.ttf", installedName)
        assertEquals("imported?name=RACE1 Brannt NCV.ttf", resolved)
        assertTrue(File(importedDir, "RACE1 Brannt NCV.ttf").isFile)

        // Verify Importer prefers Google Fonts over DaFont, falls back to DaFont, and survives offline errors
        val store = ProjectStore(tmp.newFolder("projects"))
        val xml = """<scene title="T" width="100" height="100"><text id="1" font="imported?name=RACE1 Brannt NCV.ttf"/><text id="2" font="imported?name=Roboto-Bold.ttf"/></scene>"""
        val projectBytes = makeZip("project.xml" to xml.toByteArray())
        val installedFonts = mutableSetOf<String>()
        val daCalls = mutableListOf<String>()
        val report = Importer(
            store,
            hasFont = { it in installedFonts },
            googleFont = { if ("Roboto" in it) "googlefonts?name=Roboto&weight=700" else null },
            daFont = {
                daCalls += it
                if ("RACE1 Brannt" in it) {
                    installedFonts += it
                    it
                } else null
            },
        ).import { projectBytes.inputStream() }.single()
        assertEquals(listOf("imported?name=RACE1 Brannt NCV.ttf"), daCalls)
        assertTrue(report.sections.none { section -> section.second.any { item -> "RACE1" in item.toString() } })
        val scene: Scene = store.load(report.id)!!
        assertEquals("imported?name=RACE1 Brannt NCV.ttf", scene.layers[0].node["font"])
        assertEquals("googlefonts?name=Roboto&weight=700", scene.layers[1].node["font"])

        // Offline / failing lookup must not fail import
        val offlineReport = Importer(
            store,
            hasFont = { false },
            daFont = { runCatching { throw IOException("offline") }.getOrNull() },
        ).import { projectBytes.inputStream() }.single()
        assertNotNull(offlineReport.id)
    }
}
