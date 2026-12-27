package app.absentmotion.effects

import app.absentmotion.export.ExportKind
import app.absentmotion.export.ExportMenuDefault
import app.absentmotion.export.exportMenu
import app.absentmotion.export.exportMenuText
import app.absentmotion.ui.editor.fontSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EffectSearchTest {
    private val catalog = EffectCatalog.parse { File(File(System.getProperty("am.repo") ?: "..").canonicalFile, "shared/assets/effects/$it").inputStream() }

    private fun first(query: String, vararg any: String) {
        val found = catalog.search(query).map { it.key }.take(8)
        assertTrue("\"$query\" finds one of ${any.toList()} in $found", any.any { it in found })
    }

    @Test fun effectsAreFoundByWhatTheyDo() {
        first("make the screen shake", "autoshake", "beatshake")
        first("old tv", "vhs", "scanlines")
        first("remove green background", "chromakey", "advancedchromakey")
        first("blurry background", "blur", "gaussianblur", "lensblur")
        first("shatter into pieces", "fracture3d", "brokenglass")
        first("black and white", "saturationvibrance", "duotone", "threshold")
        first("copies pop up one by one", "popcorn")
        assertTrue(catalog.search("zzqqx").isEmpty())
    }

    @Test fun exactNamesStillComeFirst() {
        for (name in listOf("Glow", "Tiles", "Motion Blur", "Mirror")) assertEquals(name, catalog.search(name).first().name)
    }

    @Test fun theExportMenuKeepsOrderAndHiddenKinds() {
        assertEquals(ExportMenuDefault, exportMenu(null))
        val menu = listOf(ExportKind.Gif to true, ExportKind.Video to true) + ExportMenuDefault.filter { it.first != ExportKind.Gif && it.first != ExportKind.Video }.map { it.first to false }
        assertEquals(menu, exportMenu(exportMenuText(menu)))
        assertEquals("a kind added later shows up", ExportKind.Xml, exportMenu("Video,-Gif").last().first)
        assertEquals("never empty", ExportMenuDefault, exportMenu(ExportMenuDefault.joinToString(",") { "-" + it.first.name }))
    }

    @Test fun fontsPreviewTheFirstLineOfTheText() {
        assertEquals("Abcdefg", fontSample(" \n "))
        assertEquals("Hello", fontSample("\n Hello \nworld"))
        assertEquals(24, fontSample("x".repeat(60)).length)
    }
}
