package com.bool.iptv

import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

internal data class VodLocale(val language: String, val country: String) {
    val wiki get() = language
    val translation get() = when (language) {
        "pt" -> if (country == "PT") "pt-PT" else "pt"
        "zh" -> if (country in setOf("TW", "HK")) "zh-TW" else "zh-CN"
        else -> language
    }
    val variant get() = when (language) {
        "zh" -> translation.lowercase(Locale.ROOT)
        else -> ""
    }
    val wikidataLabels get() = listOfNotNull(
        language.takeIf { country.length == 2 }?.let { "$it-${country.lowercase(Locale.ROOT)}" }, language,
    )

    companion object {
        fun from(language: String, country: String?) = VodLocale(
            language, country?.uppercase(Locale.ROOT)?.takeIf { it in I18n.lang(language).countries }
                ?: I18n.lang(language).newsGl,
        )
    }
}

internal data class VodMatch(
    val title: String,
    val original: String = "",
    val imdb: String = "",
    val poster: String = "",
    val wikiPoster: String = "",
    val wikiTitle: String = "",
    val year: String = "",
) {
    fun posters(provider: String) = listOf(poster, provider, wikiPoster).filter(::isPosterUrl).distinct()
}

internal data class VodSummary(val text: String, val wikipedia: String = "")
internal data class VodSearchAlias(val titleKey: String, val originalKey: String, val year: String, val series: Boolean, val originalTitle: String = "")

internal fun VodItem.lookupKey() = listOf(series, name, year, imdb, tmdb).joinToString("\u001f")

private val lookupYear = Regex("""(?<!\d)(?:18[89]\d|19\d{2}|20[0-4]\d)(?!\d)""")
private val releaseSuffix = Regex(
    """(?i)\b(?:720p|1080[pi]|2160p|4k|8k|uhd|fhd|hdr10\+?|x26[45]|h[.]?26[45]|hevc|web[ .-]?(?:dl|rip)|bluray|brrip|dvdrip|aac|dual[ .-]?audio|dubbed|group)\b""",
)
private val yearSuffix = Regex("""[\s._-]*[\[(]?((?:18[89]\d|19\d{2}|20[0-4]\d))[\])]?\s*$""")
private val episodeMarker = Regex("""(?i)\bS\d{1,2}[ ._-]*E\d{1,3}\b|(?:^|\s)\d{1,2}x\d{2,3}\b""")
internal fun isEpisodeTitle(value: String) = episodeMarker.containsMatchIn(value)
internal fun vodEpisodeNumbers(value: String): Pair<String, String>? {
    val marker = episodeMarker.find(value) ?: return null
    val numbers = Regex("""\d+""").findAll(marker.value).map { it.value.toInt().toString() }.toList()
    return numbers[0] to numbers[1]
}
private val space = Regex("""\s+""")
private val nonLetters = Regex("""[^\p{L}\p{N}]+""")
private val combiningMarks = Regex("""\p{M}+""")
private val imdbPattern = Regex("""\btt\d{5,12}\b""", RegexOption.IGNORE_CASE)
private val tmdbPattern = Regex("""\d{1,10}""")
private val styleSuffix = Regex("""\s+\((?:(?:\d{4} )?film|(?:\d{4} )?(?:TV|television) series|miniseries|série télévisée|סרט(?: [^)]*)?|סדרת טלוויזיה)\)$""", RegexOption.IGNORE_CASE)

internal fun vodTitle(raw: String): String {
    val text = Names.stripTags(Names.splitPrefix(Names.stripTags(raw.take(512))).second)
        .replace(Regex("""(?i)\.(?:mkv|mp4|avi|mov|m4v)$"""), "")
        .replace(Regex("""(?<=\p{L})[._](?=\p{L})"""), " ")
        .let { title -> episodeMarker.find(title)?.let { title.substring(0, it.range.first) } ?: title }
        .replace(releaseSuffix, " ").replace(space, " ").trim(' ', '-', '.', '_')
    // A four-digit title is often the title itself, for example 1917 or 1984.
    val suffix = yearSuffix.find(text)
    val clean = if (suffix != null && suffix.range.first > 0) {
        text.substring(0, suffix.range.first).trim(' ', '-', '.', '_')
    } else text
    return clean.takeIf { it.any(Char::isLetterOrDigit) } ?: Names.stripTags(raw.take(512))
}

internal fun vodYear(providerYear: String, raw: String = ""): String {
    val supplied = lookupYear.find(providerYear)?.value
    if (supplied != null) return supplied
    val withoutTags = raw.take(512).replace(releaseSuffix, " ").trim()
    return yearSuffix.find(withoutTags)?.takeIf { it.range.first > 0 }?.groupValues?.get(1).orEmpty()
}

internal fun imdbId(value: String): String = imdbPattern.find(value)?.value?.lowercase(Locale.ROOT)
    ?: value.trim().takeIf { it.matches(Regex("""\d{5,12}""")) }?.let { "tt$it" }.orEmpty()

internal fun isPosterUrl(value: String): Boolean = value.startsWith("https://") || value.startsWith("http://")

private fun folded(text: String, relaxed: Boolean = false): String {
    val value = if (relaxed) text.replace("&", " and ") else text
    return Normalizer.normalize(value, Normalizer.Form.NFKD).replace(combiningMarks, "")
        .lowercase(Locale.ROOT).replace(nonLetters, "")
}

internal data class VodCandidate(val id: String, val title: String, val year: String)

/** Different editions and remakes are kept distinct. The service's result order is not identity evidence. */
internal fun selectVodCandidate(names: List<String>, year: String, options: List<VodCandidate>): VodCandidate? {
    val normal = names.map { folded(it) }.filter(String::isNotEmpty).toSet()
    val relaxed = names.map { folded(it, true) }.filter(String::isNotEmpty).toSet()
    val wantedYear = year.toIntOrNull()
    val ranked = options.filter { it.id.isNotBlank() }.distinctBy { it.id }.mapNotNull { candidate ->
        val exact = folded(candidate.title) in normal
        if (!exact && folded(candidate.title, true) !in relaxed) return@mapNotNull null
        val actualYear = candidate.year.toIntOrNull()
        val yearScore = when {
            wantedYear == null -> 0
            actualYear == null -> -2
            actualYear == wantedYear -> 4
            kotlin.math.abs(actualYear - wantedYear) == 1 -> 1
            else -> return@mapNotNull null
        }
        candidate to (yearScore + if (exact) 2 else 0)
    }.sortedByDescending { it.second }
    val top = ranked.firstOrNull() ?: return null
    return top.first.takeIf { ranked.getOrNull(1)?.second != top.second }
}

internal class VodLookup(
    private val cache: JsonStore,
    private val jsonOverride: ((String) -> JSONObject?)? = null,
    private val translationOverride: ((String, String) -> String)? = null,
) {
    private val client = Net.client.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()
    private val searchClient = client.newBuilder().callTimeout(2500, TimeUnit.MILLISECONDS).build()
    private val slots = Semaphore(3)
    private val detailSlots = Semaphore(2)
    private val summarySlots = Semaphore(2)
    private val locks = List(16) { Mutex() }
    private val summaryLocks = List(16) { Mutex() }
    private val lock = Any()
    private var disk: JSONObject? = null
    private val recentMisses = object : LinkedHashMap<String, Long>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > 512
    }
    private val lifetime = TimeUnit.DAYS.toMillis(14)

    suspend fun resolve(
        raw: String, year: String, series: Boolean, imdb: String, tmdb: String, locale: VodLocale,
        alternate: String = "", itemKey: String = "", detail: Boolean = false,
    ): VodMatch = withContext(Dispatchers.IO) {
        val title = vodTitle(raw)
        val secondTitle = vodTitle(alternate)
        val wantedYear = vodYear(year, raw)
        val names = (listOf(title, secondTitle) + title.split(Regex("""\s+[|/]\s+""")))
            .map(String::trim).filter { it.isNotEmpty() }.distinct().take(4)
        val id = imdbId(imdb)
        val numericTmdb = tmdb.trim().takeIf { it.matches(tmdbPattern) }.orEmpty()
        val key = listOf("match", series, locale, names, wantedYear, id, numericTmdb).joinToString("\u001f")
        val fallback = VodMatch(title, imdb = id, year = wantedYear)
        if (names.isEmpty()) return@withContext fallback
        striped(key).withLock {
            get(key)?.let { cached ->
                if (itemKey.isNotEmpty() && cached.str("itemKey").isEmpty()) {
                    put(key, cached.put("itemKey", itemKey).put("locale", locale.toString()))
                }
                return@withLock cached.toMatch()
            }
            if (synchronized(lock) { (recentMisses[key] ?: 0L) > System.currentTimeMillis() }) return@withLock fallback
            (if (detail) detailSlots else slots).withPermit {
                val match = search(names, wantedYear, series, id, numericTmdb, locale)
                val output = match ?: fallback.copy(title = translate(title, locale).ifBlank { title })
                if (match != null || output.title != title) {
                    put(key, output.json().put("itemKey", itemKey).put("locale", locale.toString()))
                }
                else synchronized(lock) { recentMisses[key] = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(10) }
                output
            }
        }
    }

    suspend fun cachedTitles(locale: VodLocale): Map<String, List<String>> = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val data = data()
            val now = System.currentTimeMillis()
            val titles = HashMap<String, MutableList<String>>()
            for (key in data.keys()) {
                val entry = data.optJSONObject(key) ?: continue
                val item = entry.str("itemKey")
                if (item.isEmpty() || entry.str("locale") != locale.toString() || now - entry.optLong("saved") !in 0..lifetime) continue
                val aliases = titles.getOrPut(item) { mutableListOf() }
                aliases.addAll(listOf(entry.str("title"), entry.str("original")).filter(String::isNotBlank).map(Names::key))
            }
            titles
        }
    }

    suspend fun searchAliases(query: String, locale: VodLocale): List<VodSearchAlias> = withContext(Dispatchers.IO) {
        val key = Names.key(query)
        if (key.length < 3 || locale.wiki == "en") return@withContext emptyList()
        val data = wikiApi("${locale.wiki}.wikipedia.org", mapOf(
            "action" to "query", "generator" to "search", "gsrsearch" to "intitle:${query.trim().take(160)}",
            "gsrlimit" to "12", "gsrnamespace" to "0", "prop" to "pageprops|langlinks|categories", "lllang" to "en",
            "clshow" to "!hidden", "cllimit" to "max",
        ), searchClient)
        data?.optJSONObject("query")?.optJSONArray("pages").objects().mapNotNull { page ->
            val local = page.str("title")
            val titleKey = Names.key(local.replace(styleSuffix, ""))
            if (!titleKey.contains(key)) return@mapNotNull null
            val original = page.optJSONArray("langlinks").objects().firstOrNull()?.str("title").orEmpty()
            if (original.isBlank() || relatedWikiPage.containsMatchIn(original)) return@mapNotNull null
            val series = wikiWorkType(page, locale.wiki) ?: return@mapNotNull null
            val description = page.optJSONObject("pageprops")?.str("wikibase-shortdesc").orEmpty()
            val originalKey = Names.key(original.replace(styleSuffix, ""))
            val year = vodYear(description).ifBlank { vodYear(styleSuffix.find(original)?.value.orEmpty()) }
            originalKey.takeIf(String::isNotBlank)?.let { VodSearchAlias(titleKey, it, year, series, original.replace(styleSuffix, "")) }
        }
    }

    suspend fun summary(match: VodMatch, series: Boolean, providerPlot: String, locale: VodLocale): VodSummary =
        withContext(Dispatchers.IO) {
            val cleaned = plainText(providerPlot)
            if (alreadyLocal(cleaned, locale)) return@withContext VodSummary(cleaned)
            val key = listOf("summary", series, locale, match.imdb, match.wikiTitle, cleaned).joinToString("\u001f")
            summaryLocks[(key.hashCode() and Int.MAX_VALUE) % summaryLocks.size].withLock {
                get(key)?.let { return@withLock VodSummary(it.str("text"), it.str("wikipedia")) }
                summarySlots.withPermit {
                    val original = cleaned.ifBlank {
                        val cine = match.imdb.takeIf(String::isNotBlank)?.let { cineDetail(kind(series), it) }
                        plainText(cine?.str("description").orEmpty())
                    }
                    val translated = translate(original, locale)
                    val result = if (translated.isNotBlank()) VodSummary(translated) else {
                        val article = match.wikiTitle.takeIf(String::isNotBlank)?.let { wikiIntro(it, locale) }
                        if (article != null && article.text.isNotBlank()) article else VodSummary(original)
                    }
                    if (result.text.isNotBlank() && (result.text != original || locale.language == "en" || alreadyLocal(original, locale))) {
                        put(key, JSONObject().put("text", result.text).put("wikipedia", result.wikipedia))
                    }
                    result
                }
            }
        }

    private suspend fun search(
        names: List<String>, year: String, series: Boolean, imdb: String, tmdb: String, locale: VodLocale,
    ): VodMatch? = coroutineScope {
        val kind = kind(series)
        val entityRequest = if (imdb.isNotBlank() || tmdb.isNotBlank()) async {
            val property = if (imdb.isNotBlank()) "P345" else if (series) "P4983" else "P4947"
            entityByStatement(property, imdb.ifBlank { tmdb }, locale)
        } else null
        val cineRequest = if (imdb.isNotBlank()) async { cineDetail(kind, imdb) } else null
        val wikiRequest = if (entityRequest == null) async {
            wikiSearch("en", names.first(), names, year, series, locale)
        } else null
        val verifiedEntity = entityRequest?.await()
        val knownId = imdb.ifBlank { verifiedEntity?.imdb.orEmpty() }
        val cine = when {
            cineRequest != null -> cineRequest.await()
            knownId.isNotBlank() -> cineDetail(kind, knownId)
            else -> cineSearch(kind, names.first(), names, year)
                ?: names.getOrNull(1)?.let { cineSearch(kind, it, names, year) }
        }
        val canonical = cine?.str("name").orEmpty().ifBlank { verifiedEntity?.english.orEmpty() }
        val cineYear = vodYear(cine?.str("releaseInfo").orEmpty()).ifBlank { vodYear(cine?.str("year").orEmpty()) }
        val wikiYear = year.ifBlank { cineYear }
        val nativePage = if (verifiedEntity == null) {
            wikiRequest?.await()?.takeIf { wikiYear.isBlank() || it.year.isBlank() || it.year == wikiYear }
                ?: if (wikiRequest == null || wikiYear != year || (canonical.isNotBlank() && canonical != names.first())) {
                    wikiSearch("en", canonical.ifBlank { names.first() }, (listOf(canonical) + names).filter(String::isNotBlank), wikiYear, series, locale)
                } else null
        } else null
        val page = if (verifiedEntity == null && nativePage == null) {
            locale.language.takeIf { it != "en" }?.let {
                wikiSearch(it, names.first(), names, wikiYear, series, locale)
            }
        } else nativePage
        if (cine == null && page == null && verifiedEntity == null) return@coroutineScope null
        val fromCine = imdbId(cine?.str("imdb_id").orEmpty().ifBlank { cine?.str("id").orEmpty() })
        val pageEntity = page?.id?.takeIf { fromCine.isBlank() || page.article.isBlank() }
            ?.let { entity(it, locale) }
        val workId = knownId.ifBlank { fromCine }.ifBlank { pageEntity?.imdb.orEmpty() }
        val original = canonical.ifBlank { page?.english.orEmpty() }.ifBlank { names.first() }
        val identity = verifiedEntity ?: pageEntity
        val article = identity?.article.orEmpty().ifBlank { page?.article.orEmpty() }
        val nativeTitle = identity?.label.orEmpty().ifBlank { article.replace(styleSuffix, "") }
        val title = nativeTitle.ifBlank { translate(original, locale) }.ifBlank { original }
        val poster = cine?.str("poster").orEmpty().ifBlank {
            workId.takeIf(String::isNotBlank)?.let { "https://images.metahub.space/poster/medium/$it/img" }.orEmpty()
        }.replace("https://images.metahub.space/poster/small/", "https://images.metahub.space/poster/medium/")
        val wikiPoster = page?.image.orEmpty().ifBlank {
            if (verifiedEntity != null && article.isNotBlank()) wikiImage(article, locale) else ""
        }
        VodMatch(title, original.takeIf { it != title }.orEmpty(), workId, poster, wikiPoster, article,
            year.ifBlank { page?.year.orEmpty() }.ifBlank { cineYear })
    }

    private fun cineSearch(kind: String, query: String, names: List<String>, year: String): JSONObject? {
        val url = "https://v3-cinemeta.strem.io/".toHttpUrl().newBuilder().addPathSegments("catalog/$kind/top")
            .addPathSegment("search=$query.json").build().toString()
        val options = json(url)?.optJSONArray("metas").objects().filter { it.str("type") == kind }
        val pick = selectVodCandidate(names, year, options.map {
            VodCandidate(imdbId(it.str("imdb_id").ifBlank { it.str("id") }), it.str("name"), vodYear(it.str("releaseInfo")))
        })
        return options.find { imdbId(it.str("imdb_id").ifBlank { it.str("id") }) == pick?.id }
    }

    private fun cineDetail(kind: String, imdb: String): JSONObject? =
        json("https://v3-cinemeta.strem.io/meta/$kind/$imdb.json")?.optJSONObject("meta")?.takeIf { it.str("type") == kind }

    private data class WikiWork(
        val english: String, val article: String, val image: String, val year: String, val id: String,
    )

    private fun wikiSearch(
        wiki: String, query: String, names: List<String>, year: String, series: Boolean, locale: VodLocale,
    ): WikiWork? {
        val data = wikiApi("$wiki.wikipedia.org", mapOf(
            "action" to "query", "generator" to "search", "gsrsearch" to query, "gsrlimit" to "8",
            "gsrnamespace" to "0", "prop" to "pageprops|langlinks|pageimages|categories", "pithumbsize" to "480",
            "clshow" to "!hidden", "cllimit" to "max",
            "lllang" to if (wiki == locale.wiki) "en" else locale.wiki,
        )) ?: return null
        val items = data.optJSONObject("query")?.optJSONArray("pages").objects().filter {
            !relatedWikiPage.containsMatchIn(it.str("title")) && wikiWorkType(it, wiki) == series
        }
        val options = items.map {
            VodCandidate(it.str("pageid"), it.str("title").replace(styleSuffix, ""),
                vodYear(it.optJSONObject("pageprops")?.str("wikibase-shortdesc").orEmpty(), it.str("title")))
        }
        val pick = selectVodCandidate(names, year, options) ?: return null
        val page = items.find { it.str("pageid") == pick.id } ?: return null
        val link = page.optJSONArray("langlinks").objects().firstOrNull()?.str("title").orEmpty()
        val article = if (wiki == locale.wiki) page.str("title") else link
        val english = if (wiki == "en") pick.title else link.replace(styleSuffix, "").ifBlank { pick.title }
        return WikiWork(english, article, page.optJSONObject("thumbnail")?.str("source").orEmpty(), pick.year,
            page.optJSONObject("pageprops")?.str("wikibase_item").orEmpty())
    }

    private data class Entity(val imdb: String, val label: String, val english: String, val article: String)

    private fun entityByStatement(property: String, id: String, locale: VodLocale): Entity? {
        val found = wikiApi("www.wikidata.org", mapOf(
            "action" to "query", "list" to "search", "srlimit" to "2", "srsearch" to "haswbstatement:$property=$id",
            "srnamespace" to "0",
        ))?.optJSONObject("query")?.optJSONArray("search").objects().singleOrNull()?.str("title")
            ?.takeIf { it.matches(Regex("""Q\d+""")) } ?: return null
        return entity(found, locale, property, id)
    }

    private fun entity(
        qid: String, locale: VodLocale, property: String? = null, expected: String = "",
    ): Entity? {
        if (!qid.matches(Regex("""Q\d+"""))) return null
        val entity = wikiApi("www.wikidata.org", mapOf(
            "action" to "wbgetentities", "ids" to qid, "props" to "labels|sitelinks|claims",
            "languages" to (locale.wikidataLabels + "en").distinct().joinToString("|"),
            "sitefilter" to listOf("${locale.wiki}wiki", "enwiki").distinct().joinToString("|"),
        ))?.optJSONObject("entities")?.optJSONObject(qid) ?: return null
        fun statements(prop: String) = entity.optJSONObject("claims")?.optJSONArray(prop).objects().map {
            it.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.str("value").orEmpty()
        }
        if (property != null && expected !in statements(property)) return null
        val labels = entity.optJSONObject("labels")
        val article = entity.optJSONObject("sitelinks")?.optJSONObject("${locale.wiki}wiki")?.str("title").orEmpty()
        val local = locale.wikidataLabels.firstNotNullOfOrNull {
            labels?.optJSONObject(it)?.str("value")?.takeIf(String::isNotBlank)
        }.orEmpty()
        return Entity(imdbId(statements("P345").firstOrNull().orEmpty()), local,
            labels?.optJSONObject("en")?.str("value").orEmpty(), article)
    }

    private fun wikiImage(title: String, locale: VodLocale): String =
        wikiApi("${locale.wiki}.wikipedia.org", mapOf(
            "action" to "query", "titles" to title, "redirects" to "1", "prop" to "pageimages", "pithumbsize" to "480",
        ))?.optJSONObject("query")?.optJSONArray("pages").objects().firstOrNull()
            ?.optJSONObject("thumbnail")?.str("source").orEmpty()

    private fun wikiIntro(title: String, locale: VodLocale): VodSummary? {
        val args = mutableMapOf(
            "action" to "query", "titles" to title, "redirects" to "1", "prop" to "extracts|info",
            "inprop" to "url", "exintro" to "1", "explaintext" to "1",
        )
        if (locale.variant.isNotEmpty()) args["variant"] = locale.variant
        val page = wikiApi("${locale.wiki}.wikipedia.org", args)
            ?.optJSONObject("query")?.optJSONArray("pages").objects().firstOrNull() ?: return null
        return VodSummary(plainText(page.str("extract").substringBefore("\n\n")).take(1700), page.str("fullurl"))
    }

    private fun wikiApi(host: String, params: Map<String, String>, http: okhttp3.OkHttpClient = client): JSONObject? {
        val url = "https://$host/w/api.php".toHttpUrl().newBuilder()
            .addQueryParameter("format", "json").addQueryParameter("formatversion", "2")
        params.forEach(url::addQueryParameter)
        return json(url.build().toString(), http)
    }

    private fun json(url: String, http: okhttp3.OkHttpClient = client): JSONObject? {
        if (jsonOverride != null) return jsonOverride.invoke(url)
        return runCatching {
        http.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use {
            if (!it.isSuccessful) return null
                JSONObject(it.body?.string().orEmpty())
            }
        }.getOrNull()
    }

    private fun translate(text: String, locale: VodLocale): String {
        if (text.isBlank() || alreadyLocal(text, locale)) return text
        val input = text.take(3000)
        if (translationOverride != null) return translationOverride.invoke(input, locale.translation)
        return FreeAi.translate(listOf(input), locale.translation, client).firstOrNull().orEmpty().trim()
    }

    private fun striped(key: String) = locks[(key.hashCode() and Int.MAX_VALUE) % locks.size]
    private fun data() = disk ?: cache.read().also { disk = it }
    private fun get(key: String): JSONObject? = synchronized(lock) {
        data().optJSONObject(key)?.takeIf { System.currentTimeMillis() - it.optLong("saved") in 0..lifetime }
    }
    private fun put(key: String, obj: JSONObject) = synchronized(lock) {
        val data = data()
        if (data.length() >= 1400 && !data.has(key)) {
            data.keys().asSequence().sortedBy { data.optJSONObject(it)?.optLong("saved") ?: 0 }.take(150).toList()
                .forEach { data.remove(it) }
        }
        data.put(key, obj.put("saved", System.currentTimeMillis()))
        runCatching { cache.write(data) }
        Unit
    }
}

private fun kind(series: Boolean) = if (series) "series" else "movie"
private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else
    (0 until length()).mapNotNull { optJSONObject(it) }
private fun plainText(text: String): String =
    android.text.Html.fromHtml(text.take(6000), android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim()

private fun alreadyLocal(text: String, locale: VodLocale): Boolean {
    val script = when (locale.language) {
        "he" -> Character.UnicodeScript.HEBREW
        "ar" -> Character.UnicodeScript.ARABIC
        "el" -> Character.UnicodeScript.GREEK
        "ko" -> Character.UnicodeScript.HANGUL
        "hi" -> Character.UnicodeScript.DEVANAGARI
        else -> return false
    }
    val letters = text.filter(Char::isLetter)
    return letters.isNotEmpty() && letters.count { Character.UnicodeScript.of(it.code) == script } * 2 > letters.length
}

private val movieType = Regex("""\b(?:films?|movies?|motion picture)\b|סרט|película|filme|фильм|فيلم|映画|电影|電影""", RegexOption.IGNORE_CASE)
private val seriesType = Regex("""\b(?:television|tv|miniseries|web)\s*(?:series|show|drama|sitcom)?\b|série|serie|telenovela|סדר[תה]|сериал|مسلسل|电视剧|電視劇|ドラマ""", RegexOption.IGNORE_CASE)
private val wrongType = Regex("""\b(?:theme|album|soundtrack|episode|disambiguation|novel|character|video game|franchise)\b""", RegexOption.IGNORE_CASE)
private val relatedWikiPage = Regex("""^List of |\b(?:season|episode)\s+\d+\b|\([^)]*\bvideo game\)""", RegexOption.IGNORE_CASE)
private val seriesCategory = Regex("""^(?:\d{4}\s+)?(?:סדר[ות]|television (?:series|shows)|.+ television (?:series|shows)|séries? télévisées?|series de televisión|телесериалы|مسلسلات)""", RegexOption.IGNORE_CASE)
private val movieCategory = Regex("""^(?:\d{4}\s+)?(?:סרטי|סרטים|(?:(?:\w+)\s+){0,3}films(?:\b|$)|películas|filmes|фильмы|أفلام)""", RegexOption.IGNORE_CASE)

private fun wikiWorkType(page: JSONObject, wiki: String): Boolean? {
    val title = page.str("title")
    val description = page.optJSONObject("pageprops")?.str("wikibase-shortdesc").orEmpty()
    if (wrongType.containsMatchIn(description)) return null
    if (wikiType(description, title, wiki, true)) return true
    if (wikiType(description, title, wiki, false)) return false
    val categories = page.optJSONArray("categories").objects().map { it.str("title").substringAfter(':') }
    val series = categories.any(seriesCategory::containsMatchIn)
    val movie = categories.any(movieCategory::containsMatchIn)
    return if (series == movie) null else series
}

private fun wikiType(description: String, title: String, wiki: String, series: Boolean): Boolean {
    val text = "$description $title"
    if (wrongType.containsMatchIn(description) || title.endsWith("(disambiguation)")) return false
    if ((if (series) seriesType else movieType).containsMatchIn(text) &&
        !(if (series) movieType else seriesType).containsMatchIn(description)) return true
    // English pages have a searchable short description. Local pages may only have a title qualifier.
    return wiki != "en" && description.isBlank() && title.replace(styleSuffix, "") != title &&
        (if (series) seriesType else movieType).containsMatchIn(title)
}

private fun VodMatch.json() = JSONObject().put("title", title).put("original", original).put("imdb", imdb)
    .put("poster", poster).put("wikiPoster", wikiPoster).put("wikiTitle", wikiTitle).put("year", year)
private fun JSONObject.toMatch() = VodMatch(str("title"), str("original"), str("imdb"), str("poster"),
    str("wikiPoster"), str("wikiTitle"), str("year"))
