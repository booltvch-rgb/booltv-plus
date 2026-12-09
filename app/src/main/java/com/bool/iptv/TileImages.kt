package com.bool.iptv

import android.net.Uri
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/** ויקינתונים: חיפוש ישות ולוגו רשמי (מאפיין P154) מתוך ויקישיתוף. */
object Wikidata {
    private val ua = mapOf("User-Agent" to "BoolIPTV/1.4 (personal media player; Android)")
    private val okDesc = Regex(
        "channel|television|tv network|broadcast|network|streaming|sports|media company|radio|ערוץ|טלוויזיה|רשת|תאגיד|שידור|רדיו",
        RegexOption.IGNORE_CASE,
    )
    private val digits = Regex("\\d+")

    data class Hit(val id: String, val label: String, val desc: String)

    private fun search(q: String, lang: String): List<Hit> {
        val u = Uri.parse("https://www.wikidata.org/w/api.php").buildUpon()
            .appendQueryParameter("action", "wbsearchentities").appendQueryParameter("search", q)
            .appendQueryParameter("language", lang).appendQueryParameter("uselang", lang)
            .appendQueryParameter("type", "item").appendQueryParameter("limit", "7").appendQueryParameter("format", "json")
            .build().toString()
        val arr = Net.json(u, ua).optJSONArray("search") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.map { Hit(it.str("id"), it.str("label"), it.str("description")) }
    }

    /** לוגו של ערוץ, רשת או מותג. מחזיר null אם אין התאמה בטוחה. */
    fun logo(name: String): String? {
        val q = name.trim()
        if (q.length < 2) return null
        val want = digits.findAll(q).map { it.value }.toList()
        val hits = (search(q, if (Regex("[\\u0590-\\u05FF]").containsMatchIn(q)) "he" else "en") + runCatching { search(q, "en") }.getOrDefault(emptyList()))
            .distinctBy { it.id }
            .filter { okDesc.containsMatchIn(it.desc) && !it.desc.contains("disambiguation", true) && !it.desc.contains("פירושונים") }
            .filter { digits.findAll(it.label).map { d -> d.value }.toList() == want }
        if (hits.isEmpty()) return null
        val ids = hits.take(5).joinToString("|") { it.id }
        val ents = Net.json("https://www.wikidata.org/w/api.php?action=wbgetentities&props=claims&format=json&ids=$ids", ua)
            .optJSONObject("entities") ?: return null
        for (h in hits.take(5)) {
            val claims = ents.optJSONObject(h.id)?.optJSONObject("claims") ?: continue
            val p = claims.optJSONArray("P154") ?: continue
            for (i in 0 until p.length()) {
                val file = p.optJSONObject(i)?.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.str("value").orEmpty()
                if (file.isNotEmpty()) return "https://commons.wikimedia.org/wiki/Special:FilePath/${Uri.encode(file)}?width=400"
            }
        }
        return null
    }
}

/** לוגואים מוויקיפדיה לערוצים שלא נמצא להם לוגו בשום מקור אחר. */
class LogoFinder(private val store: JsonStore) {
    val map = mutableStateMapOf<String, String>() // שם ערוץ -> כתובת, או "" אם אין
    private val persisted: JSONObject = store.read()
    private val asked = ConcurrentHashMap.newKeySet<String>()
    private val sem = Semaphore(3)

    init { persisted.keys().forEach { map[it] = persisted.optString(it) } }

    fun find(scope: CoroutineScope, key: String, query: String) {
        if (map.containsKey(key) || !asked.add(key)) return
        scope.launch(Dispatchers.IO) {
            sem.withPermit {
                val r = runCatching { Wikidata.logo(query) }
                val url = r.getOrNull().orEmpty()
                withContext(Dispatchers.Main) { map[key] = url }
                if (r.isSuccess) synchronized(persisted) { persisted.put(key, url); store.write(persisted) }
            }
        }
    }
}

/** תמונה לאריח קטגוריה: דגל למדינה, לוגו למותג, צילום לנושא. */
data class TileImg(val url: String, val kind: String) // kind: flag | logo | photo

class TileImages(private val store: JsonStore, private val art: CatArt) {
    val map = mutableStateMapOf<String, TileImg>()
    private val persisted: JSONObject = store.read()
    private val mutex = Mutex()

    init {
        persisted.keys().forEach { k ->
            persisted.optJSONObject(k)?.let { map[k] = TileImg(it.str("u"), it.str("k")) }
        }
    }

    companion object {
        fun flagUrl(cc: String) = "https://flagcdn.com/w640/${cc.lowercase()}.png"

        /** מונחי חיפוש שבחרנו ידנית לכל נושא, כדי שהתמונה תהיה מדויקת. */
        val QUERIES = mapOf(
            Genre.FOOTBALL to "soccer stadium", Genre.BASKETBALL to "basketball game", Genre.TENNIS to "tennis match",
            Genre.MOTOR to "formula one car", Genre.FIGHT to "boxing ring", Genre.SPORTS to "sports stadium",
            Genre.NEWS to "television news studio", Genre.KIDS to "children playing", Genre.MUSIC to "concert stage lights",
            Genre.DOCU to "wildlife documentary", Genre.NATURE to "savanna wildlife", Genre.SCIENCE to "science laboratory",
            Genre.HISTORY to "ancient ruins", Genre.JEWISH to "western wall jerusalem", Genre.ISLAM to "mosque",
            Genre.CHRISTIAN to "church interior", Genre.COOKING to "chef cooking kitchen", Genre.TRAVEL to "travel landscape",
            Genre.LIFESTYLE to "living room interior design", Genre.COMEDY to "comedy club stage", Genre.ANIMATION to "animation studio",
            Genre.HORROR to "haunted house", Genre.SCIFI to "nebula space", Genre.ACTION to "explosion",
            Genre.THRILLER to "foggy street night", Genre.CRIME to "police car lights", Genre.WAR to "tank military museum",
            Genre.WESTERN to "monument valley", Genre.ROMANCE to "couple sunset beach", Genre.FAMILY to "family picnic",
            Genre.DRAMA to "theatre stage curtain", Genre.REALITY to "television studio", Genre.EVENTS to "stadium crowd",
            Genre.RADIO to "radio studio microphone", Genre.UHD to "television screen", Genre.SHOPPING to "shopping mall",
            Genre.EDUCATION to "classroom", Genre.WEATHER to "storm clouds sky", Genre.BUSINESS to "stock exchange",
            Genre.PODCAST to "podcast studio microphone", Genre.MOVIES to "cinema theater seats", Genre.SERIES to "watching television", Genre.GENERAL to "television broadcast",
        )
    }

    fun key(kind: CatKind, name: String) = "${kind.name}:$name"

    /** דגל מוצג מיד (בלי רשת); את השאר משלימים ברקע. */
    fun get(kind: CatKind, name: String): TileImg? {
        map[key(kind, name)]?.let { return it }
        val a = art.art(kind, name)
        if (a.country != null && a.genre == Genre.GENERAL && a.brand == null) return TileImg(flagUrl(a.country), "flag")
        return null
    }

    suspend fun ensure(kind: CatKind, cats: List<Category>) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val todo = cats.distinctBy { it.name }.filter { !map.containsKey(key(kind, it.name)) && get(kind, it.name) == null }
            for (chunk in todo.chunked(12)) {
                val res = chunk.map { c -> async { key(kind, c.name) to resolve(kind, c.name) } }.awaitAll()
                withContext(Dispatchers.Main) { res.forEach { (k, v) -> map[k] = v } }
                synchronized(persisted) {
                    res.forEach { (k, v) -> persisted.put(k, JSONObject().put("u", v.url).put("k", v.kind)) }
                    store.write(persisted)
                }
            }
        }
    }

    private fun resolve(kind: CatKind, name: String): TileImg {
        val a = art.art(kind, name)
        a.brand?.let { b ->
            TvLogos.match(b, a.country)?.let { return TileImg(it, "logo") }
            runCatching { Wikidata.logo(b) }.getOrNull()?.let { return TileImg(it, "logo") }
        }
        if (a.genre == Genre.ADULT) return TileImg("", "none")
        val q = QUERIES[a.genre] ?: return TileImg("", "none")
        val pick = (name.hashCode() and 0x7fffffff)
        runCatching { openverse(q, pick) }.getOrNull()?.let { return TileImg(it, "photo") }
        runCatching { commons(q, pick) }.getOrNull()?.let { return TileImg(it, "photo") }
        return TileImg("", "none")
    }

    private val cache = ConcurrentHashMap<String, List<String>>()

    /** Openverse: מאגר תמונות ברישיון פתוח (Flickr, ויקישיתוף ועוד), בלי מפתח. */
    private fun openverse(q: String, pick: Int): String? {
        val list = cache.getOrPut("ov:$q") {
            val u = Uri.parse("https://api.openverse.org/v1/images/").buildUpon()
                .appendQueryParameter("q", q).appendQueryParameter("page_size", "12")
                .appendQueryParameter("aspect_ratio", "wide").appendQueryParameter("mature", "false").build().toString()
            val arr = Net.json(u, mapOf("User-Agent" to "BoolIPTV/1.4 (personal media player)")).optJSONArray("results")
            val words = q.lowercase().split(" ").filter { it.length > 3 }
            val all = (0 until (arr?.length() ?: 0)).mapNotNull { arr!!.optJSONObject(it) }.filter { it.optInt("width") >= 640 }
            // עדיפות לתמונות שהכותרת שלהן מתארת את הנושא עצמו
            val relevant = all.filter { r -> val t = (r.str("title") + " " + r.str("tags")).lowercase(); words.any { it in t } }
            (relevant.ifEmpty { all }).map { it.str("thumbnail").ifEmpty { it.str("url") } }.filter { it.startsWith("http") }
        }
        return list.takeIf { it.isNotEmpty() }?.let { it[pick % minOf(it.size, 4)] }
    }

    private fun commons(q: String, pick: Int): String? {
        val list = cache.getOrPut("cm:$q") {
            val u = Uri.parse("https://commons.wikimedia.org/w/api.php").buildUpon()
                .appendQueryParameter("action", "query").appendQueryParameter("generator", "search")
                .appendQueryParameter("gsrsearch", "$q filetype:bitmap").appendQueryParameter("gsrnamespace", "6")
                .appendQueryParameter("gsrlimit", "8").appendQueryParameter("prop", "imageinfo")
                .appendQueryParameter("iiprop", "url|size").appendQueryParameter("iiurlwidth", "640")
                .appendQueryParameter("format", "json").build().toString()
            val pages = Net.json(u, mapOf("User-Agent" to "BoolIPTV/1.4 (personal media player)"))
                .optJSONObject("query")?.optJSONObject("pages") ?: return@getOrPut emptyList()
            pages.keys().asSequence().mapNotNull { pages.optJSONObject(it)?.optJSONArray("imageinfo")?.optJSONObject(0) }
                .filter { it.optInt("width") > it.optInt("height") }.map { it.str("thumburl") }.filter { it.startsWith("http") }.toList()
        }
        return list.takeIf { it.isNotEmpty() }?.let { it[pick % minOf(it.size, 6)] }
    }
}
