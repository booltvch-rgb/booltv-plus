package com.bool.iptv

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/** A public catalog reference. A page is not treated as a playable stream. */
data class PlusVodRef(val provider: String, val base: String, val type: String, val id: String, val page: String = "")

/** An external provider page, never a native playback address. */
data class WatchOption(val name: String, val detail: String, val url: String)

/** The independent, read-only public sources of BoolTV Plus. No account or APK updater. */
internal class PlusCatalog(private val cache: File) {
    companion object {
        const val ISRAEL = "plus:il"
        const val WORLD = "plus:world"
        const val VISUAL = "plus:visual"
        const val RADIO = "rb:c:IL"
        const val WORLD_RADIO = "rb:world"
        const val ISRAEL_VOD = "plus:ilvod"
        internal fun isIsraelVodCategory(id: String) = id.startsWith("$ISRAEL_VOD:")
        private val israelRows = linkedMapOf(
            "iltv_kan11" to "11", "iltv_keshet12" to "12", "iltv_reshet13" to "13",
            "iltv_kankids" to "kids", "iltv_kanarchive" to "archive"
        )
        internal fun broadcasterRow(url: String): String? = runCatching {
            val u = URI(url)
            if (u.scheme != "https" || u.userInfo != null || u.host.isNullOrBlank()) return@runCatching null
            val host = u.host.lowercase(Locale.ROOT)
            fun domain(d: String) = host == d || host.endsWith(".$d")
            when {
                domain("kan.org.il") -> "11"
                domain("mako.co.il") || domain("12plus.co.il") -> "12"
                domain("13tv.co.il") || domain("reshet.tv") -> "13"
                domain("now14.co.il") -> "14"
                else -> null
            }
        }.getOrNull()
        internal fun broadcasterPage(url: String) = broadcasterRow(url) != null
        const val MOVIES = "plus:movies"
        const val SERIES = "plus:series"
        const val CLASSICS = "plus:classics"
        const val CINEMETA = "https://v3-cinemeta.strem.io"
        const val WATCHHUB = "https://watchhub.strem.io"
        const val METADATA_PROVIDER = "Cinemeta"
        const val ISRAEL_ADDON = "https://israel-tv.israeltv2.workers.dev"
        const val ARCHIVE_ADDON = "https://archive-addon.onrender.com"
        private const val FISH = "https://raw.githubusercontent.com/Fishenzon/repo/master/plugin.video.idanplus/"
        private const val ITV = "https://dor2500.github.io/israel-tv-plus/"
        private const val MIRROR = "https://raw.githubusercontent.com/eladme2/israel-tv-plus/master/"
        private const val IPTV = "https://iptv-org.github.io/iptv/"
        private const val ROMAXA = "https://romaxa55.github.io/world_ip_tv/output/"
        private val tvNames = mapOf("11" to "Kan11.il", "12" to "Keshet12.il", "13" to "Reshet13.il", "14" to "Now14.il", "9" to "Channel9.il", "33" to "Makan33.il")
        private val aliases = mapOf(
            "kan11" to "kan11", "כאן11" to "kan11", "כאן" to "kan11", "כאן11כאן" to "kan11",
            "keshet12" to "keshet12", "קשת12" to "keshet12", "ערוץ12" to "keshet12",
            "reshet13" to "reshet13", "רשת13" to "reshet13", "ערוץ13" to "reshet13",
            "now14" to "now14", "עכשיו14" to "now14", "ערוץ14" to "now14", "channel14" to "now14",
            "channel9" to "channel9", "ערוץ9" to "channel9", "ערוץ9הישראלי" to "channel9",
            "makan33" to "makan33", "מכאן33" to "makan33", "مكان33" to "makan33",
            "כאןחינוכית" to "kaneducational", "kaneducational" to "kaneducational", "כאן23" to "kaneducational",
            "גלגלצ" to "glglz", "glglz" to "glglz", "galgalatz" to "glglz",
            "גליצהל" to "glz", "גלצ" to "glz", "glz" to "glz", "galeitzahal" to "glz",
            "כאןב" to "kanbet", "כאןברשתב" to "kanbet", "רשתב" to "kanbet", "kanbet" to "kanbet",
            "כאןגימל" to "kangimel", "רשתג" to "kangimel", "kangimel" to "kangimel", "kangimmel" to "kangimel", "כאןג" to "kangimel",
            "כאן88" to "kan88", "kan88" to "kan88", "88fm" to "kan88",
            "כאןתרבות" to "kantarbut", "kantarbut" to "kantarbut", "כאןמורשת" to "kanmoreshet",
            "kanmoreshet" to "kanmoreshet"
        )
        private val quality = Regex("""(?i)\b(?:[fuh]?hd|sd|[248]k|\d{3,4}p|backup|bkp)\b|גיבוי|שידור חי""")
        private val nonAlnum = Regex("""[^\p{L}\p{N}]""")
        internal fun norm(s: String): String = nonAlnum.replace(quality.replace(s.lowercase(Locale.ROOT), ""), "")
        private fun digest(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(12).joinToString("") { "%02x".format(it.toInt() and 255) }
        private fun idNorm(id: String) = norm(id.substringBefore('@').removeSuffix(".il"))
        internal fun channelKey(ch: Channel, category: String): String {
            val id = idNorm(ch.epgId)
            val name = norm(ch.name)
            if (category == ISRAEL || category == RADIO) {
                val k = aliases[name] ?: aliases[id] ?: tvNames[ch.epgId]?.let { idNorm(it) }?.takeIf { !ch.radio }
                return k ?: id.takeIf { it.isNotBlank() && it.any(Char::isLetter) && !ch.radio } ?: name
            }
            return ch.epgId.substringBefore('@').lowercase(Locale.ROOT).takeIf { it.isNotBlank() } ?: "${norm(ch.group)}:$name"
        }
        internal fun merge(channels: List<Channel>, category: String): List<Channel> {
            val valid = channels.filter { it.urls.isNotEmpty() && it.name.isNotBlank() }
            val knownByName = valid.filter { it.epgId.isNotBlank() }.groupBy { norm(it.name) }
                .mapValues { (_, list) -> list.map { channelKey(it, category) }.distinct() }
            return valid.groupBy { ch ->
                if (ch.epgId.isBlank()) knownByName[norm(ch.name)]?.singleOrNull() ?: channelKey(ch, category)
                else channelKey(ch, category)
            }.map { (key, same) ->
                val primary = same.first()
                val urls = same.flatMap { it.urls }.distinct()
                val headers = linkedMapOf<String, Map<String, String>>()
                for (ch in same) for (u in ch.urls) headers.putIfAbsent(u, ch.headersFor(u))
                primary.copy(id = "plus:${digest(category + key)}", categoryIds = listOf(category), urls = urls,
                    sourceHeaders = headers, icon = same.firstOrNull { it.icon.isNotBlank() }?.icon.orEmpty(),
                    epgId = same.firstOrNull { it.epgId.contains('.') }?.epgId ?: primary.epgId)
            }.sortedWith(compareBy<Channel> { if (category == ISRAEL) it.num.takeIf { n -> n in 1..99 } ?: 1000 else 0 }.thenBy { it.name.lowercase(Locale.ROOT) })
        }
        internal fun mergeVod(items: List<VodItem>): List<VodItem> = items.groupBy {
            "${norm(it.name)}:${it.series}${if (it.refs.any { ref -> ref.provider == "Internet Archive" }) ":${it.year}" else ""}"
        }.map { (key, same) ->
            val p = same.first()
            p.copy(id = "plusvod:${digest(key)}", refs = same.flatMap { it.refs }.distinct(),
                image = same.firstOrNull { it.image.isNotBlank() }?.image.orEmpty(),
                desc = same.firstOrNull { it.desc.isNotBlank() }?.desc.orEmpty())
        }
        private val visual = Regex("""(?i)mr\.?\s*bean|just\s*for\s*laughs|gags|silent\s*(film|movie|comedy)|charlie\s*chaplin|buster\s*keaton|failarmy|the\s*pet\s*collective|people\s*are\s*awesome|animal|wildlife|nature|aquarium|relax|landscape|scenic|craft|diy|woodwork|music|vevo|stingray|mtv|clubbing|dance|piano|jazz|concert|calm|lofi""")
        private val visualGroups = setOf("music", "relax", "outdoor")
        internal fun isVisual(ch: Channel) = visual.containsMatchIn(ch.name) || ch.group.lowercase(Locale.ROOT) in visualGroups
        private fun http(s: String) = s.startsWith("https://") || s.startsWith("http://")
        /** Avoid credential-style IPTV addresses and DRM-specific resolver streams in the public catalog. */
        internal fun publicMedia(s: String): Boolean = runCatching {
            val u = URI(s); http(s) && !u.host.isNullOrBlank() && u.userInfo == null &&
                !u.host.endsWith("ottrast.com", true) && !Regex("(?i)/(?:get\\.php|player_api\\.php|iptv/[^/]+/|(?:live|movie|series)/[^/]+/[^/]+/\\d+)").containsMatchIn(u.path.orEmpty()) &&
                !s.contains("license_key=", true) && !s.contains("drm=", true)
        }.getOrDefault(false)
        internal fun isModern(item: VodItem) = item.refs.any { it.provider == METADATA_PROVIDER && it.base == CINEMETA }
        internal fun mergeModern(items: List<VodItem>): List<VodItem> = items.distinctBy { it.series to it.imdb.ifBlank { it.id } }
        internal fun modernCategory(id: String) = id == MOVIES || id == SERIES
        internal fun officialPage(url: String): Boolean = runCatching {
            val u = URI(url)
            u.scheme == "https" && !u.host.isNullOrBlank() && u.userInfo == null && u.host.contains('.') &&
                u.host != "localhost" && !u.host.matches(Regex("[0-9.]+")) && !u.host.endsWith(".local")
        }.getOrDefault(false)
        internal fun freeWatch(stream: JSONObject): Boolean {
            // The service must explicitly mark a stream as free, not merely list a provider.
            if (stream.optBoolean("isSubscription") || stream.optBoolean("requiresSubscription") || stream.optBoolean("requiresPayment")) return false
            val description = (stream.str("title") + " " + stream.str("description")).lowercase(Locale.ROOT)
            if (Regex("(?i)\\b(?:rent|purchase|buy|subscription|paid|premium|trial)\\b|[$€£]\\s*[1-9]").containsMatchIn(description)) return false
            return stream.optBoolean("isFree", false) || stream.optBoolean("free", false)
        }
        internal fun watchId(imdb: String, series: Boolean, season: String, episode: String): String? {
            if (!imdb.matches(Regex("tt[0-9]+"))) return null
            if (!series) return imdb
            val s = season.toIntOrNull(); val e = episode.toIntOrNull()
            return if (s != null && s >= 0 && e != null && e > 0) "$imdb:$s:$e" else null
        }
        private fun encoded(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    }

    @Volatile private var archiveByImdb: Map<Pair<Boolean, String>, List<PlusVodRef>> = emptyMap()
    private val client = Net.client.newBuilder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS).build()
    private fun bounded(input: InputStream, max: Int = 16 * 1024 * 1024): ByteArray {
        val out = ByteArrayOutputStream(); val b = ByteArray(16384)
        while (true) { val n = input.read(b); if (n < 0) break; if (out.size() + n > max) throw IOException("Catalog too large"); out.write(b, 0, n) }
        return out.toByteArray()
    }
    private fun download(url: String): ByteArray {
        require(url.startsWith("https://"))
        return client.newCall(Request.Builder().url(url).header("Cache-Control", "no-cache").header("User-Agent", Net.UA).build()).execute().use {
            if (!it.isSuccessful) throw IOException("HTTP ${it.code}")
            bounded(it.body?.byteStream() ?: throw IOException("Empty response"))
        }
    }
    /** Parse before replacing the last good cache; a malformed/empty response cannot erase it. */
    private fun <T> cached(url: String, validate: (ByteArray) -> T): T {
        cache.mkdirs()
        val f = File(cache, digest(url))
        try {
            val b = download(url); val result = validate(b)
            runCatching { val tmp = File.createTempFile("catalog-", ".tmp", cache); try { tmp.writeBytes(b); tmp.renameTo(f) } finally { tmp.delete() } }
            return result
        } catch (e: Exception) { if (f.isFile) return validate(f.readBytes()); throw e }
    }
    private fun obj(bytes: ByteArray) = JSONObject(String(bytes, Charsets.UTF_8))
    private fun json(url: String) = cached(url) { b -> obj(b).also { require(it.length() > 0) } }
    private fun jsonFresh(url: String) = obj(download(url))
    private fun objects(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    private fun m3u(url: String, idx: Int, name: String): M3u.Result = cached(url) { bytes ->
        require(String(bytes.take(100).toByteArray(), Charsets.UTF_8).contains("#EXTM3U"))
        M3u.parse(idx, name, bytes.inputStream()).also { require(it.live.isNotEmpty() || it.vod.isNotEmpty()) }
    }
    private fun playlist(url: String, idx: Int, name: String) = m3u(url, idx, name).live.values.flatten().filter { ch -> ch.urls.all(::publicMedia) }
    private fun israelPlaylist(path: String, idx: Int, label: String): List<Channel> = try {
        playlist(ITV + path, idx, label)
    } catch (_: Exception) { playlist(MIRROR + path, idx, label) }
    private fun fishChannels(): List<Channel> {
        val data = json(FISH + "channels.json")
        return data.keys().asSequence().mapNotNull { key ->
            val row = data.optJSONObject(key) ?: return@mapNotNull null
            val d = row.optJSONObject("linkDetails") ?: return@mapNotNull null
            val radio = row.str("type") == "radio"
            // Only public direct streams; Kodi plugin callbacks and page resolvers are not video URLs.
            val url = d.str("live").ifEmpty { d.str("link") }
            if (!publicMedia(url) || !(d.optBoolean("final") || d.optBoolean("adaptive") || url.contains(".m3u8", true) || url.contains(".mpd", true) || url.contains("livedash", true) || url.contains("icecast", true) || radio && (url.contains("mp3", true) || url.contains("stream", true)))) return@mapNotNull null
            val epg = row.str("tvgID"); val name = row.str("name")
            val h = d.str("referer").takeIf(::http)?.let { mapOf("Referer" to it) }.orEmpty()
            Channel("fish:$key", name, row.str("image"), if (radio) epg else tvNames[epg] ?: epg,
                emptyList(), epg.toIntOrNull() ?: row.optInt("index", 1000), listOf(url), h, radio)
        }.toList()
    }
    private fun fishVod(): List<VodItem> {
        // The archive contains series names, images and official broadcaster page URLs, not video files.
        return cached(FISH + "series.json.zip") { bytes ->
            val a = ZipInputStream(bytes.inputStream()).use { z ->
                require(z.nextEntry != null); JSONArray(String(bounded(z, 8 * 1024 * 1024), Charsets.UTF_8))
            }
            objects(a).mapNotNull { row ->
                val title = row.str("name"); val page = row.str("url"); val u = runCatching { URI(page) }.getOrNull()
                if (title.isBlank() || u == null || !http(page) || u.host.isNullOrBlank() || listOf("kan.org.il", "mako.co.il", "12plus.co.il", "13tv.co.il", "reshet.tv", "now14.co.il").none { u.host == it || u.host.endsWith(".$it") }) return@mapNotNull null
                val image = runCatching { u.resolve(row.str("icon")).toString() }.getOrDefault("")
                VodItem("fishvod:${digest(page)}", title, image, "", "", "", true, src = "plus", desc = row.str("desc"),
                    refs = listOf(PlusVodRef("Fishenzon", "", "series", page, page)))
            }.also { require(it.isNotEmpty()) }
        }
    }
    private suspend fun addon(base: String, provider: String): List<VodItem> = supervisorScope {
        val manifest = json("$base/manifest.json")
        val catalogs = objects(manifest.optJSONArray("catalogs")).filter { cat ->
            cat.str("type") in setOf("movie", "series") && cat.str("id").isNotBlank() && objects(cat.optJSONArray("extra")).none { it.optBoolean("isRequired") }
        }
        catalogs.map { c -> async(Dispatchers.IO) {
            val type = c.str("type"); val catId = c.str("id"); val list = mutableListOf<VodItem>()
            val paging = objects(c.optJSONArray("extra")).any { it.str("name") == "skip" }
            // Fetch all available pages at launch, with a cap and duplicate-page detection.
            for (page in 0 until (if (paging) 40 else 1)) {
                val suffix = if (page == 0) ".json" else "/skip=${list.size}.json"
                val result = runCatching { json("$base/catalog/${encoded(type)}/${encoded(catId)}$suffix") }.getOrNull() ?: break
                val rows = objects(result.optJSONArray("metas"))
                val known = list.map { it.refs.first().id }.toHashSet()
                val next = rows.mapNotNull { o ->
                    val id = o.str("id"); val name = o.str("name"); if (id.isBlank() || name.isBlank() || id in known) return@mapNotNull null
                    VodItem("${provider}:${digest(id)}", name, o.str("poster"), "", o.str("imdbRating"), o.str("releaseInfo").take(4), type == "series",
                        src = "plus", desc = o.str("description"), imdb = id.takeIf { it.matches(Regex("tt\\d+")) }.orEmpty(),
                        refs = listOf(PlusVodRef(provider, base, type, id)))
                }
                if (next.isEmpty()) break
                list += next
            }
            list.toList()
        } }.awaitAll().flatten()
    }
    /** Fetch the broadcaster rows separately. Keep the upstream episode identity. */
    private fun israelItems(data: JSONObject, row: String): List<VodItem> = objects(data.optJSONArray("metas")).mapNotNull { o ->
        val id = o.str("id"); val name = o.str("name")
        val prefix = when (row) { "12" -> "mako"; "13" -> "reshet"; else -> "kan" }
        if (!id.matches(Regex("iltv_${prefix}_[0-9]+")) || name.isBlank()) return@mapNotNull null
        VodItem("plusvod:israel:$id", name, o.str("poster"), "", o.str("imdbRating"),
            o.str("releaseInfo").take(4), true, src = "plus", desc = o.str("description"),
            imdb = o.str("imdb_id"), refs = listOf(PlusVodRef("Israel TV", ISRAEL_ADDON, "series", id)))
    }
    private fun israelRow(catalog: String, row: String, query: String = ""): List<VodItem> {
        val out = linkedMapOf<String, VodItem>()
        val root = "$ISRAEL_ADDON/catalog/series/$catalog"
        var skip = 0
        val seenPages = hashSetOf<String>()
        for (n in 0 until if (query.isBlank()) 80 else 1) {
            val suffix = if (query.isNotBlank()) "/search=${encoded(query)}.json" else if (skip == 0) ".json" else "/skip=$skip.json"
            val data = runCatching { json("$root$suffix") }.getOrNull() ?: break
            val raw = objects(data.optJSONArray("metas"))
            if (raw.isEmpty() || !seenPages.add(raw.joinToString("|") { it.str("id") })) break
            israelItems(data, row).forEach { out.putIfAbsent(it.id, it) }
            skip += raw.size
        }
        return out.values.toList()
    }
    private fun israelCategory(row: String): Category = Category("$ISRAEL_VOD:$row", when(row) {
        "11" -> tr("כאן 11", "Kan 11")
        "12" -> tr("קשת 12", "Keshet 12")
        "13" -> tr("רשת 13", "Reshet 13")
        "14" -> tr("עכשיו 14", "Now 14")
        "kids" -> tr("כאן חינוכית", "Kan Educational")
        "archive" -> tr("ארכיון כאן", "Kan Archive")
        else -> tr("VOD ישראלי נוסף", "More Israeli VOD")
    })
    private fun withIsraelRefs(item: VodItem): VodItem {
        if (item.refs.any { it.base == ISRAEL_ADDON }) return item
        val row = item.refs.firstNotNullOfOrNull { broadcasterRow(it.page) } ?: return item
        val catalog = israelRows.entries.firstOrNull { it.value == row }?.key ?: return item
        val match = israelRow(catalog,row,item.name).firstOrNull { norm(it.name) == norm(item.name) } ?: return item
        return item.copy(refs = (match.refs + item.refs).distinct(), image = item.image.ifBlank { match.image })
    }
    private fun modernItems(data: JSONObject, type: String): List<VodItem> = objects(data.optJSONArray("metas")).mapNotNull { row ->
        val id = row.str("id"); val name = row.str("name")
        if (!id.matches(Regex("tt[0-9]+")) || name.isBlank()) return@mapNotNull null
        val year = row.str("releaseInfo").ifBlank { row.str("year") }.take(4)
        VodItem("plusvod:cinemeta:$type:$id", name, row.str("poster"), "", row.str("imdbRating"), year,
            type == "series", src = "plus", desc = row.str("description"), imdb = id,
            refs = listOf(PlusVodRef(METADATA_PROVIDER, CINEMETA, type, id)))
    }
    /** Bounded startup: recent, popular and top rated, not the entire IMDb database. */
    private suspend fun modernCatalog(): List<VodItem> = supervisorScope {
        val manifest = json("$CINEMETA/manifest.json")
        val currentYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val catalogs = objects(manifest.optJSONArray("catalogs"))
        val requests = listOf("movie", "series").flatMap { type ->
            val ids = catalogs.filter { it.str("type") == type }.map { it.str("id") }.toSet()
            val root = "$CINEMETA/catalog/$type"
            buildList {
                if ("year" in ids) for (year in currentYear downTo currentYear - 1) add(Triple(type, "$root/year/genre=$year.json", 0))
                if ("top" in ids) { add(Triple(type, "$root/top.json", 1)); add(Triple(type, "$root/top/skip=100.json", 1)) }
                if ("imdbRating" in ids) add(Triple(type, "$root/imdbRating.json", 2))
            }
        }
        val slots = kotlinx.coroutines.sync.Semaphore(4)
        val results = requests.map { (type, url, priority) -> async(Dispatchers.IO) {
            slots.acquire()
            try { priority to safe { modernItems(json(url), type) } } finally { slots.release() }
        } }.awaitAll()
        mergeModern(results.sortedBy { it.first }.flatMap { it.second })
    }
    /** Full remote search by user-entered or translated original title, not just startup pages. */
    suspend fun searchModern(query: String, type: String, originalTitles: List<String>): List<VodItem> = withContext(Dispatchers.IO) { supervisorScope {
        if (type !in setOf("movie", "series") || query.trim().length < 2) return@supervisorScope emptyList()
        val queries = (listOf(query) + originalTitles).map { it.trim().take(160) }.filter { it.length >= 2 }.distinct().take(4)
        val results = queries.map { text -> async {
            safe { modernItems(jsonFresh("$CINEMETA/catalog/$type/top/search=${encoded(text)}.json"), type) }
        } }.awaitAll().flatten()
        mergeModern(results).take(100)
    } }
    /** Only explicitly free WatchHub links are displayed; external sites do not provide native-player failover. */
    fun watchOptions(item: VodItem, season: String = "", episode: String = ""): List<WatchOption> {
        val id = watchId(item.imdb, item.series, season, episode) ?: return emptyList()
        val type = if (item.series) "series" else "movie"
        val response = runCatching { jsonFresh("$WATCHHUB/stream/$type/${encoded(id)}.json") }.getOrNull()
        return objects(response?.optJSONArray("streams")).mapNotNull { stream ->
            val url = stream.str("externalUrl")
            if (!officialPage(url) || !freeWatch(stream)) return@mapNotNull null
            WatchOption(stream.str("name").ifBlank { URI(url).host.orEmpty() }, stream.str("title").ifBlank { stream.str("description") }, url)
        }.distinctBy { it.url }.take(30)
    }
    private fun category(id: String) = when (id) {
        ISRAEL -> Category(id, tr("טלויזיה ישראלית", "Israeli television"))
        WORLD -> Category(id, tr("טלויזיה בינלאומית", "International television"))
        VISUAL -> Category(id, tr("בידור חזותי ומוזיקה", "Visual entertainment and music"))
        ISRAEL_VOD -> Category(id, tr("VOD ישראלי", "Israeli VOD"))
        MOVIES -> Category(id, tr("סרטים מהעולם", "International movies"))
        SERIES -> Category(id, tr("סדרות מהעולם", "International series"))
        CLASSICS -> Category(id, tr("קולנוע קלאסי ונוסטלגיה", "Classic cinema and nostalgia"))
        else -> Category(id, id)
    }
    private suspend fun <T> safe(block: suspend () -> List<T>): List<T> = try { block() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() }
    suspend fun loadLive(): M3u.Result = withContext(Dispatchers.IO) { supervisorScope {
        val il = async { safe { israelPlaylist("playlist-israel.m3u", 100, "Israel TV Plus") } }
        val fish = async { safe { fishChannels() } }
        val ilBackup = async { safe { playlist(IPTV + "countries/il.m3u", 101, "iptv-org") } }
        val radios = async { safe { israelPlaylist("radio.m3u", 102, "Israel TV Plus") } }
        val rb = async { safe { WorldRadio.stations(WorldRadio.Cat(Category(RADIO, "Israel"), "IL", null), 500) } }
        val wr = async { safe { WorldRadio.stations(WorldRadio.Cat(Category(WORLD_RADIO, "Worldwide"), null, null), 500) } }
        val world = async { safe { playlist(IPTV + "index.country.m3u", 103, "iptv-org") } }
        val worldBackup = async { safe { playlist(ROMAXA + "index.m3u", 104, "World IPTV Checker") } }
        val plex = async { safe { israelPlaylist("plex.m3u", 105, "Plex") } }
        val fi = fish.await(); val il1 = il.await(); val il2 = ilBackup.await()
        val israel = merge(il1.filterNot { it.radio } + fi.filterNot { it.radio } + il2.filterNot { it.radio }, ISRAEL)
        val radio = merge(radios.await().map { it.copy(radio = true) } + fi.filter { it.radio } + rb.await(), RADIO)
        val ilKeys = israel.map { channelKey(it, ISRAEL) }.toHashSet()
        fun isIsraeli(ch: Channel) = ch.epgId.substringBefore('@').endsWith(".il", true) ||
            channelKey(ch, ISRAEL) in ilKeys || ch.group.equals("Israel", true) || ch.group == "ישראל"
        val world1 = world.await().filterNot { it.radio || isIsraeli(it) }
        val world2 = worldBackup.await().filterNot { it.radio || isIsraeli(it) }
        val international = merge(world1 + world2 + plex.await().filterNot { it.radio || isIsraeli(it) }, WORLD)
        val metadata = runCatching { cached("https://iptv-org.github.io/api/channels.json") { b ->
            objects(JSONArray(String(b, Charsets.UTF_8))).associateBy { it.str("id").lowercase(Locale.ROOT) }
        } }.getOrDefault(emptyMap())
        val split = PublicTvGroups.split(international, metadata)
        val groups = (linkedMapOf(ISRAEL to israel.toMutableList()) + split.second +
            linkedMapOf(RADIO to radio.toMutableList(), WORLD_RADIO to wr.await().toMutableList())).filterValues { it.isNotEmpty() }
        M3u.Result(listOf(category(ISRAEL)).filter { israel.isNotEmpty() } + split.first, groups, emptyList(), emptyMap(), Xmltv.ISRAEL_GUIDE)
    } }

    suspend fun loadVod(): M3u.Result = withContext(Dispatchers.IO) { supervisorScope {
        val vod = israelRows.map { (catalog,row) -> row to async { safe { israelRow(catalog,row) } } }
        val vortSearch = async { safe { israelRow("iltv_reshet13","13","ווארט") } }
        val fv = async { safe { fishVod() } }
        val classics = async { safe { addon(ARCHIVE_ADDON, "Internet Archive") } }
        val modern = async { safe { modernCatalog() } }
        val israel = linkedMapOf<String, MutableList<VodItem>>()
        for ((row,job) in vod) israel[row] = job.await().toMutableList()
        val vort = vortSearch.await().filter { norm(it.name) == norm("ווארט") }
        israel.getOrPut("13") { mutableListOf() }.addAll(vort)
        val fishItems = fv.await()
        for (item in fishItems) {
            val row = item.refs.firstNotNullOfOrNull { broadcasterRow(it.page) } ?: continue
            // Attach official page as a fallback to an existing exact title, including Kan kids/archive.
            val candidates = if (row == "11") listOf("11","kids","archive") else listOf(row)
            val existing = candidates.firstOrNull { key -> israel[key].orEmpty().any { norm(it.name) == norm(item.name) } } ?: row
            israel.getOrPut(existing) { mutableListOf() }.add(item)
        }
        val reshet = israel.getOrPut("13") { mutableListOf() }
        // The official show page is a genuine fallback, not a fabricated video ID.
        reshet.add(VodItem("israel:vort", "ווארט", "", "", "", "", true, src="plus",
            refs=listOf(PlusVodRef("רשת 13", "", "series", "https://13tv.co.il/all-shows/vort/", "https://13tv.co.il/all-shows/vort/"))))
        val g = modern.await(); val old = mergeVod(classics.await())
        archiveByImdb = old.filter { it.imdb.isNotBlank() }.groupBy { it.series to it.imdb }.mapValues { (_, entries) -> entries.flatMap { it.refs }.distinct() }
        // Keep the two online-search categories even if their startup request temporarily failed.
        val ilCats = listOf("11","12","13","kids","archive","14").filter { !israel[it].isNullOrEmpty() }.map(::israelCategory)
        val vg = linkedMapOf<String, MutableList<VodItem>>()
        for (cat in ilCats) vg[cat.id] = mergeVod(israel[cat.id.substringAfterLast(':')].orEmpty())
            .sortedWith(compareBy<VodItem> { norm(it.name) != norm("ווארט") }.thenBy { it.name }).toMutableList()
        vg.putAll(linkedMapOf(MOVIES to g.filterNot { it.series }.toMutableList(),
            SERIES to g.filter { it.series }.toMutableList(), CLASSICS to old.toMutableList()))
        M3u.Result(emptyList(), emptyMap(), ilCats + listOf(MOVIES,SERIES,CLASSICS).map(::category), vg, null)
    } }

    fun detail(input: VodItem): DetailState {
        val item = withIsraelRefs(input)
        var page = item.refs.firstOrNull { broadcasterPage(it.page) }?.page.orEmpty()
        val refs = item.refs.filter { it.base.isNotBlank() }
        var title = item.name; var image = item.image; var plot = item.desc
        val groups = sortedMapOf<Int, MutableList<Episode>>()
        for ((i, ref) in refs.withIndex()) {
            val data = runCatching { jsonFresh("${ref.base}/meta/${encoded(ref.type)}/${encoded(ref.id)}.json").optJSONObject("meta") }.getOrNull() ?: continue
            if (ref.base == ISRAEL_ADDON) {
                val official = objects(data.optJSONArray("links")).map { it.str("url") }.firstOrNull(::broadcasterPage)
                if (official != null) page = official
            }
            if (i == 0) {
                title = data.str("name").ifEmpty { title }; image = data.str("poster").ifEmpty { image }; plot = data.str("description").ifEmpty { plot }
            }
            if (!item.series) continue
            for (v in objects(data.optJSONArray("videos"))) {
                val id = v.str("id"); if (id.isBlank()) continue
                val season = v.optInt("season", 1)
                val number = v.optInt("episode", 0).takeIf { it > 0 }?.toString().orEmpty()
                val epTitle = v.str("title").ifEmpty { v.str("name") }
                val episodes = groups.getOrPut(season) { mutableListOf() }
                val idx = episodes.indexOfFirst { e -> number.isNotEmpty() && e.num == number &&
                    (e.title.isBlank() || epTitle.isBlank() || norm(e.title) == norm(epTitle)) }
                val nextRef = ref.copy(id = id)
                if (idx < 0) episodes.add(Episode(id, number, epTitle, "", v.str("thumbnail"), "", listOf(nextRef)))
                else episodes[idx] = episodes[idx].copy(refs = (episodes[idx].refs + nextRef).distinct())
            }
        }
        val seasons = groups.mapKeys { it.key.toString() }.mapValues { (_, e) -> e.sortedBy { it.num.toIntOrNull() ?: Int.MAX_VALUE } }
        return DetailState(item, false, title = title, image = image, plot = plot, seasons = seasons, imdb = item.imdb, webPage = page,
            error = if (item.refs.any { it.base == ISRAEL_ADDON } && item.series && seasons.isEmpty() && page.isBlank()) tr("רשימת הפרקים לא התקבלה מהספק. נסו שוב.", "Episode list unavailable from provider. Retry.") else null)
    }
    /** Resolve fresh on click (signed URLs may change). Only direct HTTP streams are supported. */
    fun resolve(item: VodItem, refs: List<PlusVodRef>, title: String, season: String = "", episode: String = ""): VodMeta? {
        val sources = linkedMapOf<String, Map<String, String>>()
        val quality = linkedMapOf<String, String>()
        // IMDb identity (and exact episode number) only; never substitute unrelated films/episodes.
        val archiveRefs = archiveByImdb[item.series to item.imdb].orEmpty().mapNotNull { ref ->
            if (!item.series) ref else watchId(ref.id, true, season, episode)?.let { ref.copy(id = it) }
        }
        for (ref in (refs + archiveRefs).distinct()) {
            if (ref.base.isBlank() || ref.provider == METADATA_PROVIDER) continue
            val response = runCatching { jsonFresh("${ref.base}/stream/${encoded(ref.type)}/${encoded(ref.id)}.json") }.getOrNull() ?: continue
            for (stream in objects(response.optJSONArray("streams"))) {
                val u = stream.str("url"); if (!publicMedia(u)) continue
                val h = stream.optJSONObject("behaviorHints")?.optJSONObject("proxyHeaders")?.optJSONObject("request")
                val allowed = setOf("user-agent", "referer", "origin", "accept", "accept-language")
                val headers = h?.let { o -> o.keys().asSequence().filter { it.lowercase(Locale.ROOT) in allowed }.associateWith { o.str(it) } }.orEmpty()
                sources.putIfAbsent(u, headers)
                quality.putIfAbsent(u, stream.str("name") + " " + stream.str("title") + " " + stream.str("description") + " " + u)
            }
        }
        val order = PlaybackPriority.order(sources.keys.toList(), { 0 }, { quality[it].orEmpty() })
        val url = order.firstOrNull() ?: return null
        return VodMeta(if (item.series) "series" else "direct", item.id, "", title, item.tmdb, item.year, season, episode,
            query = item.name, imdb = item.imdb, src = "m3u", url = url, headers = sources.getValue(url), alts = order.drop(1), sourceHeaders = sources)
    }
}
