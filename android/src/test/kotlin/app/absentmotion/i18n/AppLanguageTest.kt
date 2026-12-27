package app.absentmotion.i18n

import app.absentmotion.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppLanguageTest {
    private companion object {
        const val MAX_UNTRANSLATED = 0.05
    }

    private fun pick(vararg tags: String) = AppLanguage.preselect(tags.toList())

    @Test fun thePhoneLanguageIsPreselected() {
        assertEquals(AppLanguage.English, pick("en-US"))
        assertEquals(AppLanguage.EnglishUk, pick("en-GB"))
        assertEquals(AppLanguage.Hindi, pick("hi-IN"))
        assertEquals(AppLanguage.Vietnamese, pick("vi-VN"))
        assertEquals(AppLanguage.Thai, pick("th-TH"))
        assertEquals(AppLanguage.Turkish, pick("tr-TR"))
        assertEquals(AppLanguage.Russian, pick("ru-RU"))
        assertEquals(AppLanguage.Arabic, pick("ar-EG"))
        assertEquals(AppLanguage.Arabic, pick("ar-SA-u-nu-latn"))
        assertEquals(AppLanguage.Persian, pick("fa-IR"))
        assertEquals(AppLanguage.Persian, pick("fa-AF"))
        assertEquals(AppLanguage.Persian, pick("prs"))
        assertEquals(AppLanguage.Bengali, pick("bn-BD"))
        assertEquals(AppLanguage.Bengali, pick("bn-IN"))
        assertEquals(AppLanguage.Tamil, pick("ta-IN"))
        assertEquals(AppLanguage.Tamil, pick("ta-LK"))
        assertEquals(AppLanguage.Telugu, pick("te-IN"))
        assertEquals(AppLanguage.Romanian, pick("ro-RO"))
        assertEquals(AppLanguage.Romanian, pick("ro-MD"))
    }

    @Test fun englishAndPortugueseFollowTheRegionAsAndroidDoes() {
        for (tag in listOf("en", "en-US", "en_US", "en-CA", "en-PH", "en-PR", "en-JP", "en-u-mu-celsius", "en-u-nu-latn", "en-US-u-fw-mon-mu-celsius")) assertEquals(tag, AppLanguage.English, pick(tag))
        for (tag in listOf("en-GB", "en-AU", "en-NZ", "en-IE", "en-IN", "en-ZA", "en-DE", "en-001", "en-Latn-GB", "en-GB-u-mu-fahrenhe")) assertEquals(tag, AppLanguage.EnglishUk, pick(tag))
        for (tag in listOf("pt", "pt-BR", "pt-US", "pt-u-mu-celsius")) assertEquals(tag, AppLanguage.Portuguese, pick(tag))
        for (tag in listOf("pt-PT", "pt_PT", "pt-AO", "pt-MZ", "pt-CV", "pt-Latn-PT")) assertEquals(tag, AppLanguage.PortuguesePortugal, pick(tag))
    }

    @Test fun otherRegionsFallBackToTheLanguageWeHave() {
        assertEquals(AppLanguage.Portuguese, pick("pt-BR"))
        assertEquals(AppLanguage.Portuguese, pick("pt"))
        assertEquals(AppLanguage.SpanishSpain, pick("es-ES"))
        assertEquals(AppLanguage.SpanishSpain, pick("es_ES"))
        assertEquals(AppLanguage.Spanish, pick("es"))
        assertEquals(AppLanguage.Urdu, pick("ur-PK"))
        assertEquals(AppLanguage.Korean, pick("ko-KR"))
        assertEquals(AppLanguage.ChineseTraditional, pick("zh-Hant-TW"))
        assertEquals(AppLanguage.ChineseTraditional, pick("zh-HK"))
        assertEquals(AppLanguage.ChineseTraditional, pick("zh-Hant-MY"))
        assertEquals(AppLanguage.ChineseSimplified, pick("zh-Hans-CN"))
        assertEquals(AppLanguage.ChineseSimplified, pick("zh-SG"))
        assertEquals(AppLanguage.ChineseSimplified, pick("zh"))
        assertEquals(AppLanguage.French, pick("fr-CA"))
        assertEquals(AppLanguage.German, pick("de-AT"))
        assertEquals(AppLanguage.Italian, pick("it-IT"))
        assertEquals(AppLanguage.Polish, pick("pl-PL"))
        assertEquals(AppLanguage.Ukrainian, pick("uk-UA"))
        assertEquals(AppLanguage.Japanese, pick("ja-JP"))
        assertEquals(AppLanguage.Spanish, pick("es-419"))
        assertEquals(AppLanguage.Spanish, pick("es_MX"))
        assertEquals(AppLanguage.Malay, pick("ms-SG"))
    }

    @Test fun oldAndAlternativeCodesAreUnderstood() {
        assertEquals(AppLanguage.Indonesian, pick("in-ID"))
        assertEquals(AppLanguage.Indonesian, pick("id-ID"))
        assertEquals(AppLanguage.Filipino, pick("fil-PH"))
        assertEquals(AppLanguage.Filipino, pick("tl-PH"))
        assertEquals(AppLanguage.Hindi, pick("HI"))
    }

    @Test fun unsupportedLanguagesFallBackToTheNextPhoneLanguageThenEnglish() {
        assertEquals(AppLanguage.Dutch, pick("nl-NL"))
        assertEquals(AppLanguage.English, pick("sv-SE"))
        assertEquals(AppLanguage.English, pick("cs-CZ", "sw-KE"))
        assertEquals(AppLanguage.Japanese, pick("cs-CZ", "ja-JP"))
        assertEquals(AppLanguage.Russian, pick("sv-SE", "ru-RU", "en-US"))
        assertEquals(AppLanguage.English, pick())
        assertEquals(AppLanguage.English, pick(""))
        assertNull(AppLanguage.match(listOf("sv-SE", "sw-KE")))
    }

    @Test fun theSuggestedLanguageComesFirstAndEveryLanguageOnce() {
        for (top in AppLanguage.entries) {
            val order = AppLanguage.suggestedOrder(top)
            assertEquals(top, order.first())
            assertEquals(AppLanguage.entries.toSet(), order.toSet())
            assertEquals(AppLanguage.entries.size, order.size)
        }
        assertEquals(AppLanguage.entries, AppLanguage.suggestedOrder(AppLanguage.English))
    }

    @Test fun fourteenLanguagesEachKnowTheirOwnName() {
        assertEquals(31, AppLanguage.entries.size)
        assertEquals(31, AppLanguage.entries.map { it.nativeName }.toSet().size)
        assertEquals("বাংলা", AppLanguage.Bengali.nativeName)
        assertEquals("العربية", AppLanguage.Arabic.nativeName)
        assertEquals("فارسی", AppLanguage.Persian.nativeName)
        assertEquals("हिन्दी", AppLanguage.Hindi.nativeName)
        assertEquals("Bahasa Indonesia", AppLanguage.Indonesian.nativeName)
        for (language in AppLanguage.entries) assertEquals(language, AppLanguage.match(listOf(language.tag)))
    }

    private val res = TestData.project.resolve("shared/res")

    private fun folder(language: AppLanguage) = when (language) {
        AppLanguage.English -> "values"
        AppLanguage.Indonesian -> "values-in"
        else -> "values-" + language.tag.replace("-", "-r")
    }

    private fun strings(file: File): Map<String, String> =
        Regex("""<string name="([a-z0-9_]+)"([^>]*)>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL).findAll(file.readText())
            .filter { "translatable=\"false\"" !in it.groupValues[2] }.associate { it.groupValues[1] to it.groupValues[3] }

    private fun plurals(file: File): Map<String, Map<String, String>> =
        Regex("""<plurals name="([a-z0-9_]+)"[^>]*>(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL).findAll(file.readText()).associate { p ->
            p.groupValues[1] to Regex("""<item quantity="([a-z]+)">(.*?)</item>""", RegexOption.DOT_MATCHES_ALL).findAll(p.groupValues[2])
                .associate { it.groupValues[1] to it.groupValues[2] }
        }

    @Test fun untranslatedTextStaysASmallShareAndFallsBackToEnglish() {
        val english = strings(File(res, "values/strings.xml")).keys + plurals(File(res, "values/strings.xml")).keys
        for (language in AppLanguage.entries) {
            val file = File(res, folder(language) + "/strings.xml")
            assertTrue("missing $file", file.isFile)
            val local = strings(file).keys + plurals(file).keys
            assertEquals("not in English in ${file.parentFile.name}", emptySet<String>(), local - english)
            val missing = if (language == AppLanguage.EnglishUk) emptySet() else english - local
            assertTrue("${file.parentFile.name} misses ${missing.size} of ${english.size} texts (run python3 tools/i18n_translate.py): ${missing.take(20)}",
                missing.size <= english.size * MAX_UNTRANSLATED)
        }
    }

    @Test fun britishEnglishHoldsOnlyTheTextsThatDiffer() {
        val english = strings(File(res, "values/strings.xml"))
        val british = strings(File(res, "values-en-rGB/strings.xml"))
        assertEquals(emptySet<String>(), british.filter { (key, text) -> english[key] == text }.keys)
        val american = Regex("""\b([Cc]olor|[Cc]enter|[Gg]ray|[Ff]avorite)""")
        assertEquals("add these to values-en-rGB", emptySet<String>(), english.filter { (key, text) -> american.containsMatchIn(british[key] ?: text) }.keys)
    }

    @Test fun everyTranslationKeepsThePlaceholders() {
        val english = strings(File(res, "values/strings.xml"))
        assertTrue(english.isNotEmpty())
        val placeholders = Regex("""%(\d+\$)?[sdf]""")
        for (language in AppLanguage.entries) {
            val file = File(res, folder(language) + "/strings.xml")
            assertTrue("missing $file", file.isFile)
            val local = strings(file)
            for ((key, text) in english.filterKeys { it in local }) {
                assertEquals("placeholders differ in ${file.parentFile.name} $key",
                    placeholders.findAll(text).map { it.value }.sorted().toList(), placeholders.findAll(local.getValue(key)).map { it.value }.sorted().toList())
                assertTrue("empty ${file.parentFile.name} $key", local.getValue(key).isNotBlank())
                assertTrue("unescaped apostrophe in ${file.parentFile.name} $key", !Regex("""(?<!\\)'""").containsMatchIn(local.getValue(key)))
            }
        }
        val englishPlurals = plurals(File(res, "values/strings.xml"))
        for (language in AppLanguage.entries) {
            val file = File(res, folder(language) + "/strings.xml")
            val local = plurals(file)
            for ((key, forms) in englishPlurals.filterKeys { it in local }) {
                val wanted = placeholders.findAll(forms.getValue("other")).map { it.value }.toSet()
                val got = local.getValue(key)
                assertTrue("no other form in ${file.parentFile.name} $key", "other" in got)
                assertEquals("placeholders differ in ${file.parentFile.name} $key", wanted, placeholders.findAll(got.getValue("other")).map { it.value }.toSet())
                for ((q, text) in got) {
                    assertTrue("${file.parentFile.name} $key $q", text.isNotBlank() && wanted.containsAll(placeholders.findAll(text).map { it.value }.toSet()))
                    assertTrue("unescaped apostrophe in ${file.parentFile.name} $key", !Regex("""(?<!\\)'""").containsMatchIn(text))
                }
            }
        }
        val folders = res.listFiles()!!.filter { File(it, "strings.xml").isFile }.map { it.name }.toSet()
        assertEquals(AppLanguage.entries.map(::folder).toSet(), folders)
    }

    @Test fun aLanguageChosenBeforeAndroid13IsKeptAfterTheUpgrade() {
        assertEquals(AppLanguage.Spanish, AppLanguage.match(chosenTags(emptyList(), "es")))
        assertEquals(AppLanguage.Arabic, AppLanguage.match(chosenTags(listOf("ar"), "es")))
        assertEquals(AppLanguage.Bengali, AppLanguage.match(chosenTags(null, "bn")))
        assertEquals(AppLanguage.English, AppLanguage.match(chosenTags(listOf("en"), null)))
        assertEquals(AppLanguage.Portuguese, AppLanguage.match(chosenTags(null, "pt-BR")))
        assertNull(AppLanguage.match(chosenTags(emptyList(), null)))
        assertEquals("es", legacyToMove(emptyList(), "es"))
        assertNull(legacyToMove(listOf("ar"), "es"))
        assertNull(legacyToMove(emptyList(), null))
    }

    @Test fun theSystemLanguageListMatchesTheAppLanguages() {
        val config = TestData.project.resolve("android/src/main/res/xml/locales_config.xml").readText()
        val listed = Regex("""android:name="([^"]+)"""").findAll(config).map { it.groupValues[1] }.toList()
        assertEquals(AppLanguage.entries.map { it.tag }, listed)
    }
}
