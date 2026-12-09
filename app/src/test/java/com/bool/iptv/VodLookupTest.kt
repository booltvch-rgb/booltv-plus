package com.bool.iptv

import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class VodLookupTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun matchesNoisyMovieNamesAndRejectsAmbiguousRemakes() {
        assertEquals(
            "The Good The Bad And The Ugly",
            vodTitle("IL | The.Good.The.Bad.And.The.Ugly (1966) 1080p.mkv"),
        )
        assertEquals("1966", vodYear("", "The Good The Bad And The Ugly (1966) 1080p"))
        assertEquals("1917", vodTitle("1917"))
        assertEquals("1883", vodTitle("1883 (2021)"))
        assertEquals("Game of Thrones", vodTitle("Series: Game of Thrones S02E03 1080p"))
        assertEquals("2" to "3", vodEpisodeNumbers("Game of Thrones S02E03 1080p"))
        val options = listOf(VodCandidate("first", "Dune", "1984"), VodCandidate("second", "Dune", "2021"))
        assertNull(selectVodCandidate(listOf("Dune"), "", options))
        assertEquals("first", selectVodCandidate(listOf("Dune"), "1984", options)?.id)
        assertNull(selectVodCandidate(listOf("Dune"), "1995", options))
        assertEquals("The Good, the Bad and the Ugly", M3u.entryTitle("#EXTINF:-1 group-title=\"Films, Westerns\",The Good, the Bad and the Ugly"))
    }

    @Test fun displaysIsraeliReleaseTitleTranslatedSummaryAndPosterFallbacks() = runBlocking {
        val file = File(folder.root, "metadata.json")
        val urls = java.util.Collections.synchronizedList(mutableListOf<String>())
        val store = JsonStore(file)
        val lookup = VodLookup(store, jsonOverride = { url ->
            urls.add(url)
            when {
                "/catalog/movie/" in url -> JSONObject("""{"metas":[
                    {"type":"movie","name":"The Good, the Bad, & the Ugly","id":"tt1473427","releaseInfo":"1992"},
                    {"type":"movie","name":"The Good, the Bad and the Ugly","id":"tt0060196","releaseInfo":"1966","poster":"https://images.metahub.space/poster/small/tt0060196/img"},
                    {"type":"series","name":"The Good, the Bad and the Ugly","id":"tt0000001","releaseInfo":"1966"}
                ]}""")
                "en.wikipedia.org" in url -> JSONObject("""{"query":{"pages":[{
                   "pageid":12,"title":"The Good, the Bad and the Ugly",
                   "pageprops":{"wikibase-shortdesc":"1966 film directed by Sergio Leone","wikibase_item":"Q41483"},
                   "langlinks":[{"lang":"he","title":"הטוב, הרע והמכוער"}],
                   "thumbnail":{"source":"https://upload.wikimedia.org/poster.jpg"}
                }]}}""")
                "/meta/movie/tt0060196.json" in url -> JSONObject("""{"meta":{"type":"movie","description":"Three men search for buried gold."}}""")
                else -> null
            }
        }, translationOverride = { source, target ->
            assertEquals("Three men search for buried gold.", source)
            assertEquals("he", target)
            "שלושה גברים מחפשים זהב קבור."
        })
        val locale = VodLocale("he", "IL")
        val movie = VodItem("1", "The Good The Bad And The Ugly", "", "", "", "", false)
        val item = lookup.resolve(movie.name, "", false, "", "", locale, itemKey = movie.lookupKey())
        assertEquals("הטוב, הרע והמכוער", item.title)
        assertEquals("tt0060196", item.imdb)
        assertEquals("1966", item.year)
        assertEquals(listOf("https://images.metahub.space/poster/medium/tt0060196/img",
            "https://provider.invalid/poster.jpg", "https://upload.wikimedia.org/poster.jpg"),
            item.posters("https://provider.invalid/poster.jpg"))
        assertEquals("שלושה גברים מחפשים זהב קבור.", lookup.summary(item, false, "", locale).text)
        assertTrue(urls.any { "lllang=he" in it })
        val offline = VodLookup(JsonStore(file), jsonOverride = { error("Cache should be hit") })
        assertEquals(item, offline.resolve("The Good The Bad And The Ugly", "", false, "", "", locale))
        assertEquals(listOf(movie), searchVodTitles(listOf(movie), Names.key("הרע והמכוער"), offline.cachedTitles(locale), emptyList()))
        assertEquals("שלושה גברים מחפשים זהב קבור.", offline.summary(item, false, "", locale).text)
    }

    @Test fun localSearchFindsTitlesThatWereNeverOpenedAndChecksTypeAndYear() = runBlocking {
        val lookup = VodLookup(JsonStore(File(folder.root, "search.json")), jsonOverride = { url ->
            assertTrue("he.wikipedia.org" in url)
            JSONObject("""{"query":{"pages":[{"title":"חולית (סרט, 2021)",
                "categories":[{"title":"קטגוריה:סרטי 2021"}],
                "langlinks":[{"lang":"en","title":"Dune (2021 film)"}]}]}}""")
        })
        val locale = VodLocale("he", "IL")
        val item = VodItem("1", "Dune (2021) 4K", "", "", "", "", false)
        val remake = item.copy(id = "2", name = "Dune (1984)")
        val series = item.copy(id = "3", series = true)
        val aliases = lookup.searchAliases("חולית", locale)
        assertEquals(listOf(item), searchVodTitles(listOf(item, remake, series), Names.key("חולית"), emptyMap(), aliases))
    }

    @Test fun translatesAvailableProviderSynopsisWithoutWaitingForMetadata() = runBlocking {
        val lookup = VodLookup(JsonStore(File(folder.root, "plot.json")),
            jsonOverride = { error("Provider plot already available") },
            translationOverride = { original, _ -> "תרגום של $original" })
        val summary = lookup.summary(VodMatch("Dune", imdb = "tt1160419"), false, "An epic.", VodLocale("he", "IL"))
        assertEquals("תרגום של An epic.", summary.text)
    }

    @Test fun resolvesSeriesWithItsOwnTypeAndLocalizedTitle() = runBlocking {
        val lookup = VodLookup(JsonStore(File(folder.root, "series.json")), jsonOverride = { url ->
            when {
                "/catalog/series/" in url -> JSONObject("""{"metas":[{"id":"tt0944947","type":"series","name":"Game of Thrones","releaseInfo":"2011–2019"}]}""")
                "en.wikipedia.org" in url -> JSONObject("""{"query":{"pages":[{"pageid":19,"title":"Game of Thrones","pageprops":{"wikibase-shortdesc":"2011 American fantasy television series"},"langlinks":[{"lang":"he","title":"משחקי הכס"}]}]}}""")
                else -> null
            }
        }, translationOverride = { _, _ -> error("A known local title needs no translation") })
        val result = lookup.resolve("Game of Thrones S02E03", "", true, "", "", VodLocale("he", "IL"))
        assertEquals("משחקי הכס", result.title)
        assertEquals("tt0944947", result.imdb)
    }

    @Test fun usesArabicBeforeEnglishWithoutChoosingTheTargetLanguage() {
        fun sub(id: String, language: String, downloads: Int) =
            Subs.Sub("ol", id, language, id, downloads)
        val candidates = listOf(sub("en", "en", 9000), sub("ar1", "ara", 200),
            sub("es", "es", 3500), sub("ar2", "ar-EG", 400), sub("he", "iw", 300))
        assertEquals(listOf("ar2", "ar1", "es", "en"), rankedTranslationSources(candidates, "he").map { it.fileId })
        assertEquals(listOf("es", "he", "en"), rankedTranslationSources(candidates, "ar").map { it.fileId })
    }
}
