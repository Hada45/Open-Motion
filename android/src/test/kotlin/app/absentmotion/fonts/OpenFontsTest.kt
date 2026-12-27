package app.absentmotion.fonts

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OpenFontsTest {
    private val text = File("../shared/assets/open-fonts.json").readText()
    private val families = OpenFonts.parse(text)

    @Test fun theListIsCompleteAndEveryAddressIsAllowed() {
        assertEquals(JSONObject(text).getJSONArray("fonts").length(), families.size)
        assertTrue(families.size >= 45)
        for (family in families) {
            assertTrue(family.family, family.author.isNotBlank() && family.category in 1..5 && family.files.isNotEmpty())
            assertTrue(family.family, family.licence in setOf("OFL-1.1", "Apache-2.0", "MIT"))
            assertTrue(family.family, OpenFonts.allows(family.licenceUrl))
            assertEquals(family.family, family.files.size, family.files.map { it.weight to it.italic }.toSet().size)
            for (file in family.files) {
                assertTrue(file.url, OpenFonts.allows(file.url) && Regex("/[0-9a-f]{40}/").containsMatchIn(file.url))
                assertTrue(file.url, file.size in 1..MAX_FONT_BYTES && Regex("[0-9a-f]{64}").matches(file.sha256) && file.weight in 100..900)
            }
        }
    }

    @Test fun noNameIsListedTwiceOrTakenByTheAppsOwnFonts() {
        val keys = families.map { GoogleFonts.key(it.family) }
        assertEquals(keys.size, keys.toSet().size)
        assertEquals(emptyList<String>(), keys.filter { key -> FontCatalog.entries.any { GoogleFonts.key(it.name.family) == key } })
    }

    @Test fun onlyPlainHttpsToTheListedHosts() {
        assertTrue(OpenFonts.allows("https://raw.githubusercontent.com/a/b/c/d.otf"))
        for (url in listOf("http://raw.githubusercontent.com/a", "https://raw.githubusercontent.com.example.org/a", "https://user@raw.githubusercontent.com/a", "https://raw.githubusercontent.com:8443/a", "file:///etc/hosts", "nonsense"))
            assertFalse(url, OpenFonts.allows(url))
    }

    @Test fun aChangedFileIsRefused() {
        val file = OpenFile(400, false, "", 3, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
        assertTrue(file.matches("abc".toByteArray()))
        assertFalse(file.matches("abd".toByteArray()))
        assertFalse(file.matches("abcd".toByteArray()))
    }

    @Test fun theSearchListsOpenFontsBeforeGoogleOnesWithoutDoubles() {
        val open = families.filter { it.family == "Coconat" }
        val google = listOf(GoogleFamily("Coconat", 3, setOf(400), emptySet()), GoogleFamily("Lobster", 3, setOf(400), emptySet()))
        assertEquals(listOf("Coconat", "Lobster"), OpenFonts.free(open, google, "").map { it.family })
        assertEquals(listOf("Lobster"), OpenFonts.free(open, google, "lob").map { it.family })
        assertEquals(700, open.single().file(FontName("googlefonts", "Coconat", 900))!!.weight)
    }
}
