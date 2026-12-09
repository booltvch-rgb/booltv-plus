package com.bool.iptv

import org.json.JSONArray
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * רדיו מהעולם: Radio Browser (radio-browser.info), מאגר קהילתי פתוח של כ-50,000 תחנות.
 * קטגוריה לכל מדינה ולכל סגנון; התחנות נטענות רק כשפותחים את הקטגוריה.
 */
object WorldRadio {
    const val PREFIX = "rb:"
    private val MIRRORS = listOf("de1", "de2", "fi1").map { "https://$it.api.radio-browser.info" }

    private val COUNTRIES = listOf(
        "IL", "US", "GB", "FR", "DE", "IT", "ES", "GR", "TR", "RU", "UA", "NL", "BE", "CH", "AT", "PT", "PL", "RO", "HU",
        "CZ", "SE", "NO", "DK", "FI", "IE", "CA", "MX", "BR", "AR", "CO", "CL", "AU", "NZ", "IN", "JP", "KR", "CN",
        "TH", "PH", "ID", "EG", "MA", "ZA", "NG", "AE", "CY", "JM", "CU",
    )
    private val TAGS = listOf(
        "pop" to ("פופ" to "Pop"), "rock" to ("רוק" to "Rock"), "jazz" to ("ג'אז" to "Jazz"), "classical" to ("מוזיקה קלאסית" to "Classical"),
        "news" to ("חדשות" to "News"), "talk" to ("דיבור ושיחות" to "Talk"), "electronic" to ("אלקטרונית" to "Electronic"),
        "dance" to ("דאנס" to "Dance"), "chillout" to ("צ'ילאאוט" to "Chillout"), "lounge" to ("לאונג'" to "Lounge"),
        "ambient" to ("אמביינט" to "Ambient"), "oldies" to ("אולדיז" to "Oldies"), "80s" to ("שנות ה-80" to "80s"), "90s" to ("שנות ה-90" to "90s"),
        "70s" to ("שנות ה-70" to "70s"), "hip hop" to ("היפ הופ" to "Hip hop"), "rnb" to ("R&B" to "R&B"), "soul" to ("סול" to "Soul"),
        "blues" to ("בלוז" to "Blues"), "country" to ("קאנטרי" to "Country"), "reggae" to ("רגאיי" to "Reggae"), "latin" to ("לטינית" to "Latin"),
        "metal" to ("מטאל" to "Metal"), "folk" to ("פולק" to "Folk"), "world music" to ("מוזיקת עולם" to "World music"),
        "greek" to ("יוונית" to "Greek"), "arabic" to ("ערבית" to "Arabic"), "sports" to ("ספורט" to "Sports"), "kids" to ("ילדים" to "Kids"),
        "christmas" to ("חג המולד" to "Christmas"),
    )

    data class Cat(val cat: Category, val cc: String?, val tag: String?, val language: String? = null)

    /** Built in the app language; the user's country and language come first. */
    fun categories(lang: String, cc: String?): List<Cat> {
        val loc = Locale.forLanguageTag(lang)
        fun country(c: String) = Cat(Category("${PREFIX}c:$c", tr("רדיו {0}", "Radio {0}", Locale("", c).getDisplayCountry(loc))), c, null)
        val langName = Locale.forLanguageTag(lang).getDisplayLanguage(loc)
        val language = Cat(Category("${PREFIX}l:${Locale.forLanguageTag(lang).getDisplayLanguage(Locale.ENGLISH).lowercase()}",
            tr("רדיו ב{0} מכל העולם", "{0} radio worldwide", langName)), null, null,
            Locale.forLanguageTag(lang).getDisplayLanguage(Locale.ENGLISH).lowercase())
        val countries = (listOfNotNull(cc?.uppercase()) + I18n.lang(lang).countries + COUNTRIES).distinct().map(::country)
        val tags = TAGS.map { (t, n) -> Cat(Category("${PREFIX}t:$t", tr(n.first, n.second)), null, t) }
        val israel = Cat(Category(PlusCatalog.RADIO, tr("רדיו ישראלי", "Israeli radio")), "IL", null)
        val world = Cat(Category(PlusCatalog.WORLD_RADIO, tr("רדיו בינלאומי", "International radio")), null, null)
        return listOf(israel, world, language) + countries.filter { it.cc != "IL" } + tags
    }

    private var cats: List<Cat> = emptyList()
    fun setCategories(l: List<Cat>) { cats = l }
    val all get() = cats

    fun find(id: String) = all.firstOrNull { it.cat.id == id }

    private val radioClient = Net.client.newBuilder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS).build()
    private fun get(path: String): JSONArray {
        var last: Exception? = null
        for (m in MIRRORS) {
            try {
                val t = radioClient.newCall(Request.Builder().url(m + path).header("User-Agent", "BoolTVPlus/1.0").build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    r.body?.string().orEmpty()
                }
                if (t.trimStart().startsWith("[")) return JSONArray(t)
            } catch (e: Exception) { last = e }
        }
        throw IOException(tr("מאגר הרדיו לא זמין כרגע", "The radio directory is not available right now"), last)
    }

    fun stations(c: Cat, limit: Int = 300): List<Channel> {
        val q = "hidebroken=true&order=clickcount&reverse=true&limit=$limit"
        val path = when {
            c.cc != null -> "/json/stations/search?countrycode=${c.cc}&$q"
            c.tag != null -> "/json/stations/search?tag=${URLEncoder.encode(c.tag, "UTF-8")}&tagExact=true&$q"
            c.language != null -> "/json/stations/search?language=${URLEncoder.encode(c.language, "UTF-8")}&$q"
            else -> "/json/stations/search?$q"
        }
        val a = get(path)
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.mapNotNull { o ->
            val url = o.str("url_resolved").ifEmpty { o.str("url") }
            val name = o.str("name").trim()
            if (!url.startsWith("http") || name.isEmpty()) null
            else Channel(
                PREFIX + o.str("stationuuid"), name, o.str("favicon").takeIf { it.startsWith("http") }.orEmpty(), "",
                listOf(c.cat.id), 0, urls = listOf(url), radio = true,
                group = listOf(o.str("country"), o.str("tags").split(',').take(2).joinToString(", ")).filter { it.isNotBlank() }.joinToString(" · "),
            )
        }.groupBy { it.name.lowercase(Locale.ROOT) + "|" + it.group.substringBefore(" · ") }.values.mapIndexed { i, same ->
            same.first().copy(num = i + 1, urls = same.flatMap { it.urls }.distinct())
        }
    }
}
