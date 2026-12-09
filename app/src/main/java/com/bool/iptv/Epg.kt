package com.bool.iptv

import android.util.Xml
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

class EpgRepo(
    private val xt: () -> Xtream?,
    private val xmltv: Xmltv,
    private val country: (Channel) -> String? = { null },
    private val virtualGuide: (String, Long, Boolean) -> List<Prog>? = { _, _, _ -> null },
    private val alt: (Channel) -> String? = { null },
) {
    /**
     * מצב נפרד לכל ערוץ: כשמגיע לוח שידורים של ערוץ אחד, רק האריח שלו מתעדכן
     * (מפה משותפת הייתה מרעננת את כל המסך על כל תשובה, וזה מכביד מאוד על טלוויזיות).
     */
    private val states = ConcurrentHashMap<String, MutableState<List<Prog>?>>()
    private val asked = ConcurrentHashMap<String, Long>()
    private val sem = Semaphore(4)
    private val known = ConcurrentHashMap<String, Channel>()

    private fun state(id: String) = states.getOrPut(id) { mutableStateOf(null) }

    private fun fresh(ch: Channel): Boolean {
        val t = asked[ch.id] ?: return false
        return System.currentTimeMillis() - t < 5 * 60_000
    }

    /** The full guide and the now/next cards use the same channel and language selection. */
    fun programs(ch: Channel, full: Boolean = false): List<Prog> {
        val now = System.currentTimeMillis() / 1000
        virtualGuide(ch.id, now, full)?.let { return it }
        val alias = alt(ch)
        fun window(items: List<Prog>) = if (full) items else items.filter { it.end > now }
        fun provider(): List<Prog> {
            val x = xt().takeUnless { ch.direct } ?: return emptyList()
            val list = if (full) runCatching { x.fullEpg(ch.id) }.getOrDefault(emptyList()) else emptyList()
            return window(list.ifEmpty { runCatching { x.shortEpg(ch.id) }.getOrDefault(emptyList()) })
        }
        if (xmltv.isIsraeli(ch, alias, country(ch))) {
            val local = xmltv.israelPrograms(ch, alias, if (full) now - 3 * 3600 else now)
            if (local.isNotEmpty()) return local
            return provider().filter { it.title.any { char -> char in '\u05D0'..'\u05EA' } }
        }
        val confident = { window(xmltv.confident(ch.epgId, ch.name, alias)?.let(xmltv::progsOf).orEmpty()) }
        val preferred = if (full) provider().ifEmpty(confident) else confident().ifEmpty(::provider)
        return preferred.ifEmpty { window(xmltv.lookup(ch.epgId, ch.name, alias)) }
    }

    private suspend fun load(ch: Channel) {
        val items = withContext(Dispatchers.IO) { sem.withPermit { programs(ch).take(4) } }
        withContext(Dispatchers.Main) { state(ch.id).value = items }
    }

    /** לערוץ שמתנגן: נטען ברקע של האפליקציה. */
    fun want(scope: CoroutineScope, ch: Channel) {
        if (ch.kids || fresh(ch)) return
        asked[ch.id] = System.currentTimeMillis()
        known[ch.id] = ch
        scope.launch { runCatching { load(ch) }.onFailure { asked.remove(ch.id) } }
    }

    /** לאריח בשורה: רץ בתוך האריח, ומתבטל כשהאריח יוצא מהמסך (גלילה מהירה לא מצברת בקשות). */
    suspend fun fetch(ch: Channel) {
        if (ch.kids || ch.radio || fresh(ch)) return
        delay(300)
        asked[ch.id] = System.currentTimeMillis()
        known[ch.id] = ch
        try { load(ch) } catch (e: Throwable) { asked.remove(ch.id); if (e is kotlinx.coroutines.CancellationException) throw e }
    }

    fun now(id: String, clock: Long): Pair<Prog?, Prog?> {
        val t = clock / 1000
        val ps = virtualGuide(id, t, false) ?: state(id).value ?: return null to null
        val i = ps.indexOfFirst { it.start <= t && it.end > t }
        return (if (i >= 0) ps[i] else null) to (if (i >= 0) ps.getOrNull(i + 1) else ps.firstOrNull { it.start > t })
    }

    fun loaded(id: String) = id.startsWith("kids:") || state(id).value != null
    fun empty(id: String) = state(id).value?.isEmpty() == true
    fun reset() { refreshJob?.cancel(); asked.clear(); states.values.forEach { it.value = null }; known.clear() }

    private var refreshJob: Job? = null

    /** Match in the background before refreshing the affected cards on the UI thread. */
    fun refreshMatched(scope: CoroutineScope) {
        refreshJob?.cancel()
        refreshJob = scope.launch {
            val candidates = known.values.map { ch ->
                Triple(ch, alt(ch), states[ch.id]?.value.isNullOrEmpty())
            }
            val matches = withContext(Dispatchers.Default) {
                candidates.filter { (ch, alias, needsGuide) ->
                    needsGuide || xmltv.isIsraeli(ch, alias, country(ch)) ||
                        xmltv.confident(ch.epgId, ch.name, alias) != null
                }
            }
            for ((ch) in matches) {
                if (known[ch.id] != ch) continue
                asked.remove(ch.id)
                want(scope, ch)
            }
        }
    }

    /** אחרי שלוח שידורים נוסף נטען: מנסה שוב את הערוצים שעדיין אין להם מידע. */
    fun retryEmpty(scope: CoroutineScope) {
        for (ch in known.values) if (states[ch.id]?.value.isNullOrEmpty()) { asked.remove(ch.id); want(scope, ch) }
    }
}

/** לוח שידורים ממקורות XMLTV (כולל קבצי gz), נשמר רק חלון של כ-20 שעות. */
class Xmltv internal constructor(
    private val openSource: (String, (InputStream) -> Unit) -> Unit = { url, consume -> Net.stream(url, block = consume) },
) {
    @Volatile private var progs: Map<String, List<Prog>> = emptyMap()
    @Volatile private var names: Map<String, String> = emptyMap()
    @Volatile private var icons: Map<String, String> = emptyMap()

    /** Guide channels: id → display names (for smart matching). */
    @Volatile private var guideChannels: Map<String, List<String>> = emptyMap()
    /** Matches found by AI or by hand: channel name → guide channel id. */
    val aiMap = java.util.concurrent.ConcurrentHashMap<String, String>()

    companion object {
        private const val BASE = "https://epgshare01.online/epgshare01/"
        const val ISRAEL_GUIDE = BASE + "epg_ripper_IL1.xml.gz"
        @Volatile private var index: List<String> = emptyList()

        /** epgshare01 publishes one or more guides per country (IL1, US2, CA2…); the list is read from the site. */
        fun countryGuides(cc: String): List<String> {
            val c = cc.uppercase().let { if (it == "GB") "UK" else it }
            if (c == "IL") return listOf(ISRAEL_GUIDE)
            if (index.isEmpty()) index = runCatching {
                Regex("epg_ripper_[A-Z_0-9]+\\.xml\\.gz").findAll(Net.text(BASE)).map { it.value }.distinct().toList()
            }.getOrDefault(emptyList())
            val files = index.filter { Regex("epg_ripper_${c}\\d+\\.xml\\.gz").matches(it) }
            return (files.ifEmpty { listOf("epg_ripper_${c}1.xml.gz") }).map { BASE + it }
        }

        /** Words that say nothing about which channel it is. */
        private val NOISE = setOf("hd", "fhd", "uhd", "sd", "4k", "8k", "hevc", "h265", "h264", "tv", "channel", "ch", "il", "israel", "isr",
            "ערוץ", "שידור", "חי", "בשידור", "ישיר", "the", "backup", "raw", "60fps", "50fps", "vip", "premium", "multi", "audio", "orig", "original")

        /**
         * The same word in Hebrew and English (and spelling variants) becomes one token, so that "KAN 11" meets
         * "כאן 11", "Sport 5 Gold" meets "ספורט 5 גולד", "Reshet 13" meets "רשת".
         */
        private val ALIASES: Map<String, List<String>> = mapOf(
            "כאן" to listOf("kan"), "ספורט" to listOf("sport"), "גולד" to listOf("gold"), "לייב" to listOf("live"),
            "פלוס" to listOf("plus"), "סטארס" to listOf("stars"), "דיסני" to listOf("disney"), "גוניור" to listOf("junior"),
            "ניקלודיאון" to listOf("nickelodeon"), "nick" to listOf("nickelodeon"), "נשיונל" to listOf("national"), "natgeo" to listOf("national", "geographic"), "nat" to listOf("national"),
            "גיאוגרפיק" to listOf("geographic"), "גאוגרפיק" to listOf("geographic"), "geo" to listOf("geographic"), "דיסקברי" to listOf("discovery"),
            "ויוה" to listOf("viva"), "בייבי" to listOf("baby"), "סלקום" to listOf("cellcom"), "קידס" to listOf("kids"), "ילדים" to listOf("kids"),
            "הילדים" to listOf("kids"), "kid" to listOf("kids"), "הכנסת" to listOf("knesset"), "כנסת" to listOf("knesset"),
            "חינוכית" to listOf("educational"), "hinuchit" to listOf("educational"), "chinuchit" to listOf("educational"), "education" to listOf("educational"),
            "מכאן" to listOf("makan"), "מוזיקה" to listOf("music"), "מוסיקה" to listOf("music"), "musica" to listOf("music"),
            "היסטוריה" to listOf("history"), "ההיסטוריה" to listOf("history"), "הוט" to listOf("hot"), "בידור" to listOf("entertainment"),
            "ישראלי" to listOf("israeli"), "דוק" to listOf("docu"), "דוקו" to listOf("docu"), "doco" to listOf("docu"), "doc" to listOf("docu"),
            "documentary" to listOf("docu"), "יורוספורט" to listOf("eurosport"), "לוגי" to listOf("logi"), "יויו" to listOf("yoyo"), "הופ" to listOf("hop"),
            "ילדותי" to listOf("yalduti"), "קשת" to listOf("keshet", "12"), "keshet" to listOf("keshet", "12"), "רשת" to listOf("reshet", "13"),
            "reshet" to listOf("reshet", "13"), "עכשיו" to listOf("now"), "קומדיה" to listOf("comedy"), "ההומור" to listOf("comedy"), "humor" to listOf("comedy"),
            "טיולים" to listOf("travel"), "הטיולים" to listOf("travel"), "האופנה" to listOf("fashion"), "ftv" to listOf("fashion"),
            "הכלכלה" to listOf("economy"), "כלכלה" to listOf("economy"), "business" to listOf("economy"), "ניוז" to listOf("news"), "חדשות" to listOf("news"),
            "פוד" to listOf("food"), "פודי" to listOf("foody"), "וואלה" to listOf("walla"), "אגו" to listOf("ego"), "דרמות" to listOf("drama"),
            "הדרמות" to listOf("drama"), "dramas" to listOf("drama"), "טורקיות" to listOf("turkish"), "הטורקיות" to listOf("turkish"),
            "ספרדיות" to listOf("spanish"), "הספרדיות" to listOf("spanish"), "הודיות" to listOf("indian"), "ההודיות" to listOf("indian"),
            "סדרות" to listOf("series"), "סרטים" to listOf("movies"), "movie" to listOf("movies"), "films" to listOf("movies"), "film" to listOf("movies"),
            "zoom" to listOf("zoom"), "זום" to listOf("zoom"), "טין" to listOf("teen"), "ים" to listOf("yam"), "תיכוני" to listOf("tichoni"),
            "mediterranean" to listOf("yam", "tichoni"), "הידברות" to listOf("hidabroot"), "hidabrut" to listOf("hidabroot"),
        )

        private val nameQuotes = Regex("[’'׳\"״`]")
        private val nameSeparators = Regex("[^\\p{L}\\p{N}]+")
        private val letterDigitBoundary = Regex("(?<=\\d)(?=\\p{L})|(?<=\\p{L})(?=\\d)")
        private val number = Regex("\\d+")

        fun tokens(s: String): List<String> {
            val t = java.text.Normalizer.normalize(Names.splitPrefix(s).second, java.text.Normalizer.Form.NFKC).lowercase()
                .replace(nameQuotes, "").replace("+", " plus ").replace(nameSeparators, " ").trim()
                .replace(letterDigitBoundary, " ")
            return t.split(' ').filter { it.isNotEmpty() && it !in NOISE }.flatMap { ALIASES[it] ?: listOf(it) }.distinct()
        }

        private val israelProviderPrefix = Regex("^(?:yes|hot|cellcom|partner|freetv|יס|הוט|סלקום|פרטנר)\\s*[:|–-]?\\s+", RegexOption.IGNORE_CASE)
        private fun israelKey(name: String) = tokens(Names.stripTags(name)).joinToString("")
        private fun israelLabels(name: String): List<String> {
            val raw = Names.stripTags(Names.splitPrefix(name).second)
            return listOf(raw, raw.replace(israelProviderPrefix, "")).distinct()
        }
        private val israelIds = buildMap<String, List<String>> {
            fun channel(ids: List<String>, vararg aliases: String) {
                for (name in aliases) put(israelKey(name), ids)
            }
            channel(listOf("כאן.11.il", "ערוץ.11.כאן.שידור.חי.il"), "11", "כאן", "כאן 11", "ערוץ 11", "Kan", "Kan 11", "Channel 11")
            channel(listOf("קשת.il", "ערוץ.12.שידור.חי.il"), "12", "קשת", "קשת 12", "ערוץ 12", "Keshet", "Keshet 12", "Channel 12")
            channel(listOf("רשת.il"), "13", "רשת", "רשת 13", "ערוץ 13", "Reshet", "Reshet 13", "Channel 13")
            channel(listOf("ערוץ.14.HD.il", "ערוץ.14.שידור.חי.il"), "14", "עכשיו 14", "ערוץ 14", "Now 14", "Channel 14")
            channel(listOf("ערוץ.9.il", "ערוץ.9.שידור.חי.il"), "ערוץ 9", "9 канал", "Channel 9", "Israel 9")
            channel(listOf("כאן.חינוכית.il"), "כאן חינוכית", "חינוכית", "Kan Educational")
            channel(listOf("מכאן.il"), "מכאן", "מכאן 33", "Makan", "Makan 33")
            channel(listOf("ערוץ.הכנסת.il"), "ערוץ הכנסת", "הכנסת", "Knesset")
            channel(listOf("עברית.i24.il"), "i24 עברית", "i24NEWS עברית", "i24 Hebrew", "i24 News Hebrew")
            channel(listOf("5SPORT.HD.il", "ספורט.5.שידור.חי.il"), "ספורט 5", "ערוץ הספורט", "Sport 5", "5 Sport", "Sport 5 Israel")
            channel(listOf("5PLUS.HD.il", "ספורט.5.פלוס.il"), "5 פלוס", "ספורט 5 פלוס", "ספורט 5+", "5+", "Sport 5 Plus", "5 Plus", "5 Sport Plus", "Sport 5+")
            channel(listOf("5LIVE.HD.il", "ספורט.5.לייב.il"), "5 לייב", "ספורט 5 לייב", "5 Live", "Sport 5 Live", "5 Sport Live")
            channel(listOf("5GOLD.il", "ספורט.5.גולד.il"), "5 גולד", "ספורט 5 גולד", "5 Gold", "Sport 5 Gold", "5 Sport Gold")
            channel(listOf("5STARS.il"), "5 סטארס", "ספורט 5 סטארס", "5 Stars", "Sport 5 Stars", "5 Sport Stars")
            channel(listOf("ONE.HD.il", "ערוץ.one.שידור.חי.il"), "ONE", "ערוץ ONE", "וואן", "ספורט ONE")
            channel(listOf("ONE2.HD.il"), "ONE 2", "ערוץ ONE 2", "וואן 2")
        }

        private fun digits(t: List<String>) = t.flatMap { number.findAll(it).map { m -> m.value.trimStart('0') }.toList() }.toSet()
    }

    private data class MatchLabel(val id: String, val words: Set<String>)
    @Volatile private var labelsByNumber: Map<Set<String>, List<MatchLabel>> = emptyMap()

    @Volatile private var israelNames: Map<String, List<String>> = emptyMap()
    @Volatile private var israelProgs: Map<String, List<Prog>> = emptyMap()

    private fun israelAliases(ch: Channel, alt: String?): List<String> =
        listOfNotNull(ch.name, ch.epgId.removeSuffix(".il"), alt).flatMap(::israelLabels)
            .flatMap { israelIds[israelKey(it)].orEmpty() }.distinct()

    fun isIsraeli(ch: Channel, alt: String?, categoryCountry: String? = null): Boolean {
        val country = CatArt.validCountry(Names.splitPrefix(ch.name).first)
            ?: CatArt.validCountry(Names.splitPrefix(ch.group).first)
            ?: categoryCountry
            ?: CatArt.guess(CatKind.LIVE, ch.group).country
            ?: CatArt.guess(CatKind.LIVE, ch.name).country
        if (country != null) return country == "IL"
        return ch.epgId.endsWith(".il", true) || ch.name.any { it in '\u05D0'..'\u05EA' } ||
            ch.group.any { it in '\u05D0'..'\u05EA' } || israelAliases(ch, alt).isNotEmpty()
    }

    fun israelPrograms(ch: Channel, alt: String?, now: Long): List<Prog> {
        val schedules = israelProgs
        val keys = listOfNotNull(ch.name, alt, ch.epgId.removeSuffix(".il")).flatMap(::israelLabels)
        val mapped = israelAliases(ch, alt)
        val exact = keys.flatMap { name ->
            israelNames.filter { (id, dns) ->
                id.equals(ch.epgId, true) || (dns + id.removeSuffix(".il")).any { israelKey(it) == israelKey(name) }
            }.keys
        }
        val tokenSets = keys.map { tokens(it).toSet() }.filter { it.isNotEmpty() }
        val tokenMatches = israelNames.filter { (id, dns) ->
            (dns + id.removeSuffix(".il")).any { tokens(it).toSet() in tokenSets }
        }.keys
        val candidates = if (mapped.isNotEmpty()) mapped else (exact + tokenMatches).distinct()
        val upcoming = candidates.mapNotNull { id ->
            schedules[id]?.filter { it.end > now }?.takeIf { it.isNotEmpty() }?.let { id to it }
        }
        if (mapped.isEmpty() && upcoming.size > 1) {
            val exactUpcoming = upcoming.filter { it.first in exact }
            if (exactUpcoming.size == 1) return exactUpcoming.single().second
            return emptyList()
        }
        return upcoming.firstOrNull { (_, items) -> items.any { it.start <= now } }?.second
            ?: upcoming.firstOrNull()?.second.orEmpty()
    }

    private val loaded = HashSet<String>()

    /** Replaces everything with these sources. */
    @Synchronized
    fun load(urls: List<String>) {
        loaded.clear()
        add(urls, replace = true)
    }

    /** Adds sources that were not loaded yet (for example the guide of a country the user just opened). */
    @Synchronized
    fun add(urls: List<String>, replace: Boolean = false): Boolean {
        val fresh = urls.distinct().filterNot { it in loaded }
        if (fresh.isEmpty()) return false
        val p = HashMap<String, MutableList<Prog>>()
        if (!replace) progs.forEach { (k, v) -> p[k] = v.toMutableList() }
        val n = if (replace) HashMap<String, String>() else HashMap(names)
        val ic = if (replace) HashMap<String, String>() else HashMap(icons)
        val gc = HashMap<String, MutableList<String>>()
        if (!replace) guideChannels.forEach { (k, v) -> gc[k] = v.toMutableList() }
        var updated = false
        for (url in fresh) {
            val sourcePrograms = HashMap<String, MutableList<Prog>>()
            val sourceNames = HashMap<String, String>()
            val sourceIcons = HashMap<String, String>()
            val sourceChannels = HashMap<String, MutableList<String>>()
            try {
                openSource(url) { parse(it, sourcePrograms, sourceNames, sourceIcons, sourceChannels, url == ISRAEL_GUIDE) }
            } catch (_: Exception) { continue }
            if (sourcePrograms.isEmpty()) continue
            loaded.add(url)
            updated = true
            if (url == ISRAEL_GUIDE) {
                israelProgs = sourcePrograms.mapValues { (_, items) -> items.sortedBy { it.start } }
                israelNames = sourceChannels
            }
            sourcePrograms.forEach { (id, items) -> p.putIfAbsent(id, items) }
            sourceNames.forEach { (key, id) -> n.putIfAbsent(key, id) }
            sourceIcons.forEach { (id, icon) -> ic.putIfAbsent(id, icon) }
            sourceChannels.forEach { (id, labels) -> gc.getOrPut(id) { mutableListOf() }.addAll(labels) }
        }
        if (!updated) return false
        p.values.forEach { l -> l.sortBy { it.start } }
        progs = p
        names = n
        icons = ic
        labelsByNumber = buildMap<Set<String>, MutableList<MatchLabel>> {
            for ((id, displayNames) in gc) {
                if (id !in p) continue
                for (label in displayNames.distinct()) {
                    val normalized = tokens(label)
                    if (normalized.isNotEmpty()) {
                        getOrPut(digits(normalized)) { mutableListOf() }.add(MatchLabel(id, normalized.toSet()))
                    }
                }
            }
        }
        guideChannels = gc
        return true
    }

    /** לוגו מתוך לוח השידורים, לפי שם הערוץ. */
    fun iconFor(name: String): String? {
        val cid = names[Names.key(Names.splitPrefix(name).second)] ?: return null
        return icons[cid]
    }

    fun lookup(epgId: String, name: String, alt: String? = null): List<Prog> {
        val id = match(epgId, name, alt) ?: return emptyList()
        return progs[id].orEmpty()
    }

    /**
     * Which guide channel is this. In order: the provider's epg id (also without case), the exact name,
     * a match found earlier by AI, then a careful fuzzy match: the same numbers, and most of the words in common.
     */
    fun progsOf(id: String) = progs[id].orEmpty()

    /** A match good enough to prefer it over the provider's own guide. */
    fun confident(epgId: String, name: String, alt: String? = null): String? = matchScored(epgId, name, alt)?.takeIf { it.second >= 0.75 }?.first

    fun match(epgId: String, name: String, alt: String? = null): String? = matchScored(epgId, name, alt)?.first

    private fun matchScored(epgId: String, name: String, alt: String?): Pair<String, Double>? {
        val p = progs
        if (epgId.isNotEmpty()) {
            if (p.containsKey(epgId)) return epgId to 1.0
            p.keys.firstOrNull { it.equals(epgId, true) }?.let { return it to 1.0 }
        }
        aiMap[name]?.let { if (it.isNotEmpty() && p.containsKey(it)) return it to 1.0 }
        for (n in listOfNotNull(name, alt)) names[Names.key(Names.splitPrefix(n).second)]?.let { if (p.containsKey(it)) return it to 0.9 }
        for (n in listOfNotNull(name, alt)) {
            val t = tokens(n)
            if (t.isEmpty()) continue
            val d = digits(t)
            val words = t.toSet()
            var best: String? = null; var bestScore = 0.0
            for ((id, candidateWords) in labelsByNumber[d].orEmpty()) {
                if (id !in p) continue
                val shared = words.count { it in candidateWords }
                if (shared == 0) continue
                val score = shared.toDouble() / (words.size + candidateWords.size - shared)
                if (score > bestScore) { bestScore = score; best = id }
            }
            if (best != null && bestScore >= 0.5) return best to bestScore
        }
        return null
    }

    /** Guide channels to offer the AI for matching (id and name). */
    fun candidates(): List<Pair<String, String>> = guideChannels.filterKeys { progs.containsKey(it) }
        .map { (id, n) -> id to n.joinToString(" / ") }

    fun hasGuides() = guideChannels.isNotEmpty()
    fun hasIsraelGuide() = israelProgs.values.any { it.lastOrNull()?.end?.let { end -> end > System.currentTimeMillis() / 1000 } == true }

    private fun parse(ins: InputStream, p: HashMap<String, MutableList<Prog>>, n: HashMap<String, String>, ic: HashMap<String, String>,
                      gc: HashMap<String, MutableList<String>>, preferHebrew: Boolean) {
        val now = System.currentTimeMillis() / 1000
        val lo = now - 3 * 3600
        val hi = now + 18 * 3600
        val xp = Xml.newPullParser()
        xp.setInput(ins, null)
        var curCh: String? = null
        var field: String? = null
        var inProg = false
        var pStart = 0L; var pEnd = 0L; var pCh = ""
        val title = StringBuilder(); val desc = StringBuilder()
        var bestTitle = ""; var bestDesc = ""; var titleRank = 0; var descRank = 0; var lang = ""
        fun rank(text: String): Int = when {
            text.isBlank() -> 0
            lang.lowercase().substringBefore('-') in setOf("he", "iw", "heb") -> 3
            text.any { it in '\u05D0'..'\u05EA' } -> 2
            else -> 1
        }
        var ev = xp.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            when (ev) {
                XmlPullParser.START_TAG -> when (xp.name) {
                    "channel" -> curCh = xp.getAttributeValue(null, "id")
                    "display-name" -> field = if (curCh != null) "dn" else null
                    "icon" -> {
                        val c = curCh
                        val src = xp.getAttributeValue(null, "src")
                        if (c != null && !src.isNullOrBlank()) ic.putIfAbsent(c, src)
                        field = null
                    }
                    "programme" -> {
                        inProg = true
                        pStart = time(xp.getAttributeValue(null, "start")); pEnd = time(xp.getAttributeValue(null, "stop"))
                        pCh = xp.getAttributeValue(null, "channel").orEmpty()
                        bestTitle = ""; bestDesc = ""; titleRank = 0; descRank = 0
                    }
                    "title", "desc" -> if (inProg) {
                        field = xp.name
                        lang = xp.getAttributeValue(null, "lang").orEmpty()
                        if (field == "title") title.clear() else desc.clear()
                    }
                    else -> field = null
                }
                XmlPullParser.TEXT -> when (field) {
                    "dn" -> {
                        val k = Names.key(Names.splitPrefix(xp.text).second); val c = curCh
                        if (k.isNotEmpty() && c != null) { n.putIfAbsent(k, c); gc.getOrPut(c) { mutableListOf() }.add(xp.text.trim()) }
                    }
                    "title" -> title.append(xp.text)
                    "desc" -> desc.append(xp.text)
                }
                XmlPullParser.END_TAG -> {
                    when (xp.name) {
                        "title" -> if (inProg && field == "title") {
                            val value = title.toString().trim()
                            val score = if (preferHebrew) rank(value) else if (value.isBlank()) 0 else 1
                            if (score > titleRank) { bestTitle = value; titleRank = score }
                        }
                        "desc" -> if (inProg && field == "desc") {
                            val value = desc.toString().trim()
                            val score = if (preferHebrew) rank(value) else if (value.isBlank()) 0 else 1
                            if (score > descRank) { bestDesc = value; descRank = score }
                        }
                        "channel" -> curCh = null
                        "programme" -> {
                            inProg = false
                            if (pStart > 0 && pEnd > lo && pStart < hi && titleRank >= (if (preferHebrew) 2 else 1))
                                p.getOrPut(pCh) { mutableListOf() }.add(Prog(bestTitle, bestDesc, pStart, pEnd))
                        }
                    }
                    field = null
                }
            }
            ev = xp.next()
        }
    }

    private fun time(s: String?): Long {
        if (s.isNullOrBlank()) return 0
        return try {
            val withZone = s.trim().length > 14
            val f = SimpleDateFormat(if (withZone) "yyyyMMddHHmmss Z" else "yyyyMMddHHmmss", Locale.US)
            if (!withZone) f.timeZone = TimeZone.getTimeZone("UTC")
            (f.parse(s.trim())?.time ?: 0L) / 1000
        } catch (e: Exception) { 0 }
    }
}
