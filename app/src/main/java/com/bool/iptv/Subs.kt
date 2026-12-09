package com.bool.iptv

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

/**
 * כתוביות מהרשת משני מקורות:
 *  - Wizdom: כתוביות בעברית, בלי מפתח. מחפש לפי מזהה IMDb (מגיע מהספק או מ-Wikidata).
 *  - OpenSubtitles: כל השפות, דורש מפתח API (והתחברות להגדלת המכסה).
 */
class Subs(private val cfg: () -> Config, private val dir: File) {
    data class Sub(val source: String, val fileId: String, val lang: String, val name: String, val downloads: Int, val link: String = "") {
        val key get() = "$source-$fileId"
        val sourceName get() = when (source) { "wz" -> "Wizdom"; "ai" -> tr("תרגום אוטומטי", "Machine translation"); else -> "OpenSubtitles" }
    }
    data class Result(val subs: List<Sub>, val notes: List<String>)

    // ------------------------------------------------------------ search
    fun search(m: VodMeta): Result {
        val c = cfg()
        val notes = mutableListOf<String>()
        val wz = mutableListOf<Sub>()
        val os = mutableListOf<Sub>()
        if ("he" in c.langOrder) {
            try { wz += wizdom(m) } catch (e: Exception) { notes += "Wizdom: ${explain(e)}" }
        }
        if (c.osKey.isNotBlank()) {
            try { os += openSubtitles(m) } catch (e: Exception) { notes += "OpenSubtitles: ${explain(e)}" }
        }
        // בלי מפתח (או אם הממשק הרשמי לא החזיר כלום): הממשק הקלאסי של OpenSubtitles, שלא דורש מפתח
        if (os.isEmpty()) {
            try { os += openSubtitlesClassic(m) } catch (e: Exception) { notes += "OpenSubtitles: ${explain(e)}" }
        }
        val order = c.langOrder
        val all = (wz + os).sortedBy { order.indexOf(it.lang).let { i -> if (i < 0) 99 else i } }
        return Result(all, notes)
    }

    /**
     * הממשק הקלאסי של OpenSubtitles (rest.opensubtitles.org): חיפוש לפי מזהה IMDb, בלי מפתח ובלי חשבון.
     * מחזיר עשרות כתוביות בעברית לסרטים מוכרים (למשל 41 ל"מטריקס") וגם לפרקי סדרות.
     */
    data class TranslationSource(val name: String, val language: String, val text: String)

    fun translationSource(m: VodMeta, target: String): TranslationSource? {
        fun attached(): TranslationSource? = m.subUrl.takeIf(String::isNotBlank)?.let { url ->
            runCatching { decode(Net.bytes(url)) }.getOrNull()?.takeIf { AiSubs.parse(it).isNotEmpty() }
                ?.let { TranslationSource("Internet Archive", "", it) }
        }
        // A direct episode with no series/episode numbers can't safely be matched by name alone.
        if (m.kind == "iaep" || (m.src == "m3u" && m.kind == "series" && m.episode.isBlank())) return attached()
        val preferred = translationLanguages.filterNot { languageCode(it) == languageCode(target) }
        val known = if (cfg().osKey.isNotBlank()) {
            runCatching { openSubtitles(m, preferred) }.getOrDefault(emptyList())
        } else emptyList()
        fun classic(language: String): List<Sub> =
            runCatching { openSubtitlesClassic(m, language, limitByLanguage = true) }.getOrDefault(emptyList())

        val tried = HashSet<String>()
        fun choose(options: List<Sub>): TranslationSource? {
            for (sub in rankedTranslationSources(options.filter { it.key !in tried }, target).take(12)) {
                tried += sub.key
                val text = runCatching { download(sub).readText() }.getOrNull() ?: continue
                if (AiSubs.parse(text).isNotEmpty()) return TranslationSource(sub.sourceName, languageCode(sub.lang), text)
            }
            return null
        }
        if ("ar" in preferred) {
            choose(known.filter { languageCode(it.lang) == "ar" } + classic("ara"))?.let { return it }
        }
        // The classic endpoint accepts a single language per request. Its broad result is also capped.
        val any = classic("all")
        val gendered = preferred.filterNot { it == "en" }.toSet()
        choose((known + any).filter { languageCode(it.lang) in gendered })?.let { return it }
        attached()?.let { return it }
        if ("en" in preferred) {
            choose((known + any).filter { languageCode(it.lang) == "en" })?.let { return it }
            choose(classic("eng"))?.let { return it }
        }
        return choose(any)
    }

    private fun openSubtitlesClassic(m: VodMeta, langsOverride: String? = null, limitByLanguage: Boolean = false): List<Sub> {
        val imdb = (m.imdb.takeIf { it.startsWith("tt") } ?: imdbFor(m) ?: throw IOException(tr("לא נמצא מזהה IMDb לתוכן הזה", "No IMDb id found for this title")))
            .filter { it.isDigit() }.padStart(7, '0')
        if (langsOverride == null) {
            return cfg().langOrder.mapNotNull { LANG3[it] }.ifEmpty { listOf("heb") }.distinct()
                .flatMap { lang -> runCatching { openSubtitlesClassic(m, lang) }.getOrDefault(emptyList()) }
        }
        val langs = langsOverride
        val path = if (m.season.isNotEmpty() && m.episode.isNotEmpty())
            "episode-${m.episode.toIntOrNull() ?: m.episode}/imdbid-$imdb/season-${m.season.toIntOrNull() ?: m.season}/sublanguageid-$langs"
        else "imdbid-$imdb/sublanguageid-$langs"
        val text = Net.text("https://rest.opensubtitles.org/search/$path", CLASSIC_UA).trim()
        if (!text.startsWith("[")) return emptyList()
        val arr = JSONArray(text)
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { it.str("SubFormat").equals("srt", true) && it.str("SubDownloadLink").startsWith("http") }
            .map {
                Sub("ol", it.str("IDSubtitleFile"), it.str("ISO639").lowercase(),
                    it.str("SubFileName").removeSuffix(".srt"), it.str("SubDownloadsCnt").toIntOrNull() ?: 0, it.str("SubDownloadLink"))
            }
            .distinctBy { it.fileId }
            .sortedByDescending { it.downloads }
            .let { options ->
                if (limitByLanguage) options.groupBy { languageCode(it.lang) }.values.flatMap { it.take(2) }
                else options.take(25)
            }
    }

    private fun wizdom(m: VodMeta): List<Sub> {
        val imdb = m.imdb.takeIf { it.startsWith("tt") } ?: imdbFor(m) ?: throw IOException(tr("לא נמצא מזהה IMDb לתוכן הזה", "No IMDb id found for this title"))
        var u = "https://wizdom.xyz/api/search?action=by_id&imdb=$imdb"
        if (m.season.isNotEmpty() && m.episode.isNotEmpty())
            u += "&season=${m.season.toIntOrNull() ?: m.season}&episode=${m.episode.toIntOrNull() ?: m.episode}"
        val text = Net.text(u).trim()
        if (!text.startsWith("[")) return emptyList()
        val arr = JSONArray(text)
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .map { Sub("wz", it.str("id"), "he", it.str("versioname").trimStart(':', '.', ' '), 0) }
            .filter { it.fileId.isNotEmpty() }
    }

    private fun openSubtitles(m: VodMeta, order: List<String> = cfg().langOrder): List<Sub> {
        val c = cfg()
        val base = mapOf("languages" to order.sorted().joinToString(","))
        val (title, year) = titleYear(m)
        val query = title.lowercase()
        val tmdb = m.tmdb.filter { it.isDigit() }
        val imdb = m.imdb.filter { it.isDigit() }
        val tries = mutableListOf<Map<String, String>>()
        if (m.season.isNotEmpty() && m.episode.isNotEmpty()) {
            val ep = mapOf("season_number" to (m.season.toIntOrNull() ?: 0).toString(), "episode_number" to (m.episode.toIntOrNull() ?: 0).toString())
            if (imdb.isNotEmpty()) tries += base + ep + ("parent_imdb_id" to imdb.trimStart('0'))
            if (tmdb.isNotEmpty()) tries += base + ep + ("parent_tmdb_id" to tmdb)
            if (query.isNotEmpty()) tries += base + ep + ("query" to query)
        } else {
            if (imdb.isNotEmpty()) tries += base + ("imdb_id" to imdb.trimStart('0'))
            if (tmdb.isNotEmpty()) tries += base + ("tmdb_id" to tmdb)
            if (query.isNotEmpty()) tries += base + ("query" to query) + (if (year.isNotEmpty()) mapOf("year" to year) else emptyMap())
        }
        var lastError: Exception? = null
        for (p in tries) {
            val qs = p.toSortedMap().entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8").replace("%2C", ",")}" }
            val data = try {
                Net.json("$defaultApi/subtitles?$qs", osHeaders(c, false)).optJSONArray("data")
            } catch (e: Exception) { lastError = e; null } ?: continue
            val res = (0 until data.length()).mapNotNull { i ->
                val a = data.optJSONObject(i)?.optJSONObject("attributes") ?: return@mapNotNull null
                val f = a.optJSONArray("files")?.optJSONObject(0) ?: return@mapNotNull null
                Sub("os", f.str("file_id"), a.str("language").lowercase(), a.str("release").ifEmpty { f.str("file_name") }, a.optInt("download_count"))
            }
            if (res.isNotEmpty()) return res.sortedByDescending { it.downloads }
        }
        lastError?.let { throw it }
        return emptyList()
    }

    // ------------------------------------------------------------ IMDb lookup via Wikidata
    private val imdbCache = ConcurrentHashMap<String, String>()

    private fun titleYear(m: VodMeta): Pair<String, String> {
        val raw = Names.stripTags(Names.splitPrefix(Names.stripTags(m.query)).second).replace(Regex("^[A-Za-z]{2,3}\\s*-\\s*"), "")
        val year = m.year.ifEmpty { Regex("""\b(19|20)\d{2}\b""").find(raw)?.value.orEmpty() }
        val title = Names.cleanTitle(raw.replace(Regex("""\(?\b(19|20)\d{2}\b\)?"""), " "))
        return title to year
    }

    fun imdbFor(m: VodMeta): String? {
        val series = m.season.isNotEmpty()
        val tmdb = m.tmdb.filter { it.isDigit() }
        val (title, year) = titleYear(m)
        val key = "${if (series) "tv" else "mv"}|$tmdb|$title|$year"
        imdbCache[key]?.let { return it.ifEmpty { null } }
        var r: String? = null
        if (tmdb.isNotEmpty()) r = runCatching {
            sparql("SELECT ?imdb WHERE { ?i wdt:${if (series) "P4983" else "P4947"} \"$tmdb\"; wdt:P345 ?imdb. FILTER(STRSTARTS(?imdb,\"tt\")) } LIMIT 1")
                .firstOrNull()?.first
        }.getOrNull()
        if (r == null && title.isNotBlank()) {
            val parts = (listOf(title) + title.split(Regex("\\s+[-|/]\\s+"))).map { it.trim() }.filter { it.length >= 2 }.distinct()
            val esc = { t: String -> t.replace("\\", "\\\\").replace("\"", "\\\"") }
            val values = parts.joinToString(" ") { "\"${esc(it)}\"@en \"${esc(it)}\"@he" }
            r = runCatching {
                val rows = sparql("SELECT ?imdb ?d WHERE { VALUES ?l { $values } ?i rdfs:label ?l; wdt:P345 ?imdb. " +
                    "OPTIONAL { ?i wdt:P577 ?d } FILTER(STRSTARTS(?imdb,\"tt\")) } LIMIT 30")
                val y = year.toIntOrNull()
                if (y == null) rows.firstOrNull()?.first
                else rows.minByOrNull { (_, d) -> d.take(4).toIntOrNull()?.let { kotlin.math.abs(it - y) } ?: 50 }?.first
            }.getOrNull()
        }
        // גיבוי: החיפוש החופשי של OpenSubtitles מכיר גם שמות מתועתקים ("Mehmeticik Kut'ul Amare")
        if (r == null && title.isNotBlank()) r = runCatching { imdbByQuery(title, year, series) }.getOrNull()
        imdbCache[key] = r.orEmpty()
        return r
    }

    private fun fold(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKD)
        .replace(Regex("\\p{M}+"), "").lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "")

    private fun ratio(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val prev = IntArray(b.length + 1) { it }; val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            System.arraycopy(cur, 0, prev, 0, cur.size)
        }
        return 1.0 - prev[b.length].toDouble() / maxOf(a.length, b.length)
    }

    /** מזהה IMDb לפי חיפוש חופשי ב-OpenSubtitles, רק כשהשם שחזר דומה מאוד לשם שלנו. */
    private fun imdbByQuery(title: String, year: String, series: Boolean): String? {
        val q = URLEncoder.encode(title.lowercase(), "UTF-8").replace("+", "%20")
        val text = Net.text("https://rest.opensubtitles.org/search/query-$q/sublanguageid-all", CLASSIC_UA).trim()
        if (!text.startsWith("[")) return null
        val arr = JSONArray(text)
        val want = fold(title)
        val y = year.toIntOrNull()
        var best: Pair<Double, String>? = null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val kind = o.str("MovieKind")
            val name = o.str("MovieName").substringBefore("\" Episode").substringBefore("\" ").trim('"', ' ')
            val id = when {
                series && kind == "tv series" -> o.str("IDMovieImdb")
                series && kind == "episode" -> o.str("SeriesIMDBParent")
                !series && kind == "movie" -> o.str("IDMovieImdb")
                else -> ""
            }.filter { it.isDigit() }.trimStart('0')
            if (id.isEmpty()) continue
            if (!series && y != null && o.str("MovieYear").toIntOrNull()?.let { kotlin.math.abs(it - y) > 1 } == true) continue
            val score = ratio(want, fold(name))
            if (score >= 0.8 && (best == null || score > best.first)) best = score to id
        }
        return best?.let { "tt" + it.second.padStart(7, '0') }
    }

    /** מחזיר זוגות של (imdb, תאריך). */
    private fun sparql(q: String): List<Pair<String, String>> {
        val j = Net.json("https://query.wikidata.org/sparql?format=json&query=" + URLEncoder.encode(q, "UTF-8"),
            mapOf("Accept" to "application/sparql-results+json"))
        val b = j.optJSONObject("results")?.optJSONArray("bindings") ?: return emptyList()
        return (0 until b.length()).mapNotNull { b.optJSONObject(it) }.map {
            (it.optJSONObject("imdb")?.str("value").orEmpty()) to (it.optJSONObject("d")?.str("value").orEmpty())
        }.filter { it.first.isNotEmpty() }
    }

    // ------------------------------------------------------------ download
    fun download(s: Sub): File {
        val f = File(dir, "${s.key}.srt")
        if (f.exists() && f.length() > 0) return f
        if (s.source == "ai") throw IOException(tr("התרגום עדיין לא מוכן", "The translation is not ready yet"))
        val raw = when (s.source) {
            "wz" -> unzipSrt(Net.bytes("https://wizdom.xyz/api/files/sub/${s.fileId}"))
            "ol" -> Net.bytes(s.link, CLASSIC_UA) // Net מפרק gzip לבד
            else -> osDownload(s)
        }
        val text = stripAds(decode(raw).replace("\r\n", "\n").replace(Regex("""\{\\[^}]*\}"""), ""))
        if (!text.contains("-->")) throw IOException(tr("הקובץ שהתקבל אינו כתובית תקינה", "The file is not a valid subtitle"))
        f.writeText(text, Charsets.UTF_8)
        return f
    }

    /** מסיר כתוביות פרסומת שמוזרקות לקבצים ("Watch online...", כתובות אתרים). */
    private fun stripAds(srt: String): String {
        val ad = Regex("""osdb\.link|opensubtitles|www\.|https?://|subtitles by|advertise|watch online""", RegexOption.IGNORE_CASE)
        return srt.split(Regex("\n\\s*\n")).filterNot { block ->
            val textLines = block.lines().dropWhile { !it.contains("-->") }.drop(1)
            textLines.isNotEmpty() && textLines.any { ad.containsMatchIn(it) }
        }.joinToString("\n\n")
    }

    private fun unzipSrt(b: ByteArray): ByteArray {
        if (b.size < 4 || b[0] != 'P'.code.toByte() || b[1] != 'K'.code.toByte()) return b
        ZipInputStream(b.inputStream(), Charsets.ISO_8859_1).use { z ->
            var e = z.nextEntry
            var fallback: ByteArray? = null
            while (e != null) {
                if (!e.isDirectory) {
                    val data = z.readBytes()
                    if (e.name.lowercase().endsWith(".srt")) return data
                    if (fallback == null) fallback = data
                }
                e = z.nextEntry
            }
            return fallback ?: throw IOException(tr("קובץ הכתוביות ריק", "The subtitle file is empty"))
        }
    }

    private val defaultApi = "https://api.opensubtitles.com/api/v1"
    private var api = defaultApi
    @Volatile private var token: String? = null
    private var tokenFor = ""
    private var tokenAt = 0L

    private fun osHeaders(c: Config, auth: Boolean): Map<String, String> {
        val h = mutableMapOf("Api-Key" to c.osKey, "User-Agent" to "BoolIPTV v1.0", "Accept" to "application/json")
        if (auth) token(c)?.let { h["Authorization"] = "Bearer $it" }
        return h
    }

    @Synchronized private fun token(c: Config): String? {
        if (c.osUser.isBlank() || c.osPass.isBlank()) return null
        val k = c.osKey + "|" + c.osUser + "|" + c.osPass
        if (token != null && tokenFor == k && System.currentTimeMillis() - tokenAt < 20 * 3600_000L) return token
        val j = try {
            JSONObject(Net.post("$defaultApi/login", JSONObject().put("username", c.osUser).put("password", c.osPass).toString(), osHeaders(c, false)))
        } catch (e: Exception) { throw IOException(tr("ההתחברות ל-OpenSubtitles נכשלה: {0}", "Signing in to OpenSubtitles failed: {0}", explain(e))) }
        token = j.str("token").ifEmpty { null }
        val base = j.str("base_url").trim().trimEnd('/').removePrefix("https://")
        api = if (base.isNotEmpty()) "https://$base/api/v1" else defaultApi
        tokenFor = k
        tokenAt = System.currentTimeMillis()
        return token
    }

    private fun osDownload(s: Sub): ByteArray {
        val c = cfg()
        val j = try {
            JSONObject(Net.post("$api/download", JSONObject().put("file_id", s.fileId.toLong()).toString(), osHeaders(c, true)))
        } catch (e: IOException) { throw IOException(explain(e)) }
        val link = j.str("link").ifEmpty { throw IOException(j.str("message").ifEmpty { "OpenSubtitles לא החזיר קישור הורדה" }) }
        return Net.bytes(link)
    }

    private fun decode(b: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString().removePrefix("\uFEFF")
    } catch (e: CharacterCodingException) {
        try { String(b, Charset.forName("windows-1255")) } catch (e2: Exception) { String(b, Charsets.ISO_8859_1) }
    }

    companion object {
        private val CLASSIC_UA = mapOf("User-Agent" to "TemporaryUserAgent", "X-User-Agent" to "TemporaryUserAgent")
        private val LANG3 = mapOf("he" to "heb", "en" to "eng", "ar" to "ara", "ru" to "rus", "fr" to "fre", "es" to "spa",
            "de" to "ger", "it" to "ita", "pt" to "por", "tr" to "tur", "nl" to "dut", "pl" to "pol", "ro" to "rum", "uk" to "ukr", "el" to "ell", "hu" to "hun", "cs" to "cze", "sv" to "swe", "hi" to "hin", "zh" to "chi", "ja" to "jpn", "ko" to "kor")

        fun explain(e: Exception): String {
            val m = e.message.orEmpty()
            return when {
                "HTTP 401" in m -> tr("מפתח ה-API או פרטי ההתחברות לא תקינים", "The API key or the login details are wrong")
                "HTTP 403" in m -> tr("הבקשה נדחתה. בדקו את מפתח ה-API", "The request was refused. Check the API key")
                "HTTP 406" in m || "HTTP 429" in m || "quota" in m.lowercase() || "remaining" in m.lowercase() ->
                    tr("נגמרה מכסת ההורדות היומית. התחברות עם שם משתמש בהגדרות מגדילה אותה", "The daily download quota is used up. Signing in with a user name in Settings raises it")
                m.contains("Unable to resolve host") || m.contains("timeout", true) -> tr("אין חיבור לשרת", "No connection to the server")
                else -> m.ifEmpty { e.toString() }
            }
        }
    }
}

private val translationLanguages = listOf("ar", "es", "fr", "it", "pt", "ru", "uk", "pl", "he", "en")

private fun languageCode(value: String): String = when (val language = value.lowercase().substringBefore('-').substringBefore('_')) {
    "ara" -> "ar"
    "heb", "iw" -> "he"
    "eng" -> "en"
    else -> language
}

internal fun rankedTranslationSources(options: List<Subs.Sub>, target: String): List<Subs.Sub> {
    val order = translationLanguages.withIndex().associate { (index, language) -> language to index }
    return options.distinctBy { it.key }.filter { languageCode(it.lang).isNotBlank() && languageCode(it.lang) != languageCode(target) }
        .sortedWith(compareBy<Subs.Sub> { order[languageCode(it.lang)] ?: order.size }.thenByDescending { it.downloads })
        .groupBy { languageCode(it.lang) }.values.flatMap { it.take(2) }
}
