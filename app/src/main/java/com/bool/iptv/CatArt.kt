package com.bool.iptv

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.ChildCare
import androidx.compose.material.icons.filled.Church
import androidx.compose.material.icons.filled._18UpRating
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Forest
import androidx.compose.material.icons.filled._4k
import androidx.compose.material.icons.filled.HistoryEdu
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.LocalMovies
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.LocalPolice
import androidx.compose.material.icons.filled.MilitaryTech
import androidx.compose.material.icons.filled.Mosque
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.Sports
import androidx.compose.material.icons.filled.SportsBasketball
import androidx.compose.material.icons.filled.SportsMma
import androidx.compose.material.icons.filled.SportsMotorsports
import androidx.compose.material.icons.filled.SportsSoccer
import androidx.compose.material.icons.filled.SportsTennis
import androidx.compose.material.icons.filled.Stadium
import androidx.compose.material.icons.filled.Synagogue
import androidx.compose.material.icons.filled.TheaterComedy
import androidx.compose.material.icons.filled.Theaters
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** סוגי תוכן: לכל אחד סמל וגוון משלו. הסדר קובע: ספורט ספציפי לפני ספורט כללי, ז'אנר לפני "סרטים". */
enum class Genre(val icon: ImageVector, val hue: Float, pattern: String) {
    ADULT(Icons.Filled._18UpRating, 330f, "18\\+|adult|xxx|למבוגרים|porn"),
    FOOTBALL(Icons.Filled.SportsSoccer, 125f, "כדורגל|football|soccer|premier league|la ?liga|serie a|bundesliga|champions|ligue 1|كرة"),
    BASKETBALL(Icons.Filled.SportsBasketball, 25f, "כדורסל|basket|\\bnba\\b|euroleague"),
    TENNIS(Icons.Filled.SportsTennis, 75f, "טניס|tennis"),
    MOTOR(Icons.Filled.SportsMotorsports, 0f, "מרוצ|\\bf1\\b|formula|motogp|nascar|racing"),
    FIGHT(Icons.Filled.SportsMma, 350f, "\\bufc\\b|\\bmma\\b|boxing|אגרוף|\\bwwe\\b|wrestling|היאבקות"),
    SPORTS(Icons.Filled.Sports, 140f, "ספורט|sport|bein|espn|eurosport|dazn|رياض"),
    NEWS(Icons.Filled.Newspaper, 210f, "חדשות|news|أخبار|\\bcnn\\b|i24"),
    KIDS(Icons.Filled.ChildCare, 45f, "ילד|kids|child|cartoon|junior|disney|nick|baby|פעוט|أطفال"),
    MUSIC(Icons.Filled.MusicNote, 290f, "מוזיק|מוסיק|music|\\bmtv\\b|hits|موسيق"),
    DOCU(Icons.Filled.Explore, 170f, "דוקו|documentar|nat ?geo|discovery|history channel"),
    NATURE(Icons.Filled.Forest, 130f, "טבע|nature|wild|animal|חיות"),
    SCIENCE(Icons.Filled.Science, 190f, "מדע(?! בדיוני)|science(?! fiction)|tech"),
    HISTORY(Icons.Filled.HistoryEdu, 35f, "היסטור|history"),
    JEWISH(Icons.Filled.Synagogue, 220f, "יהדות|תורה|קודש|jewish|torah|חב\"ד"),
    ISLAM(Icons.Filled.Mosque, 150f, "islam|quran|قرآن|إسلام"),
    CHRISTIAN(Icons.Filled.Church, 260f, "christ|gospel|god ?tv|church"),
    COOKING(Icons.Filled.Restaurant, 20f, "בישול|אוכל|food|cook|kitchen|chef"),
    TRAVEL(Icons.Filled.Flight, 195f, "טיול|travel|תיירות"),
    LIFESTYLE(Icons.Filled.Spa, 320f, "לייף|lifestyle|fashion|אופנה|home|garden"),
    COMEDY(Icons.Filled.TheaterComedy, 50f, "קומדי|comedy|הומור|كوميد"),
    ANIMATION(Icons.Filled.Animation, 280f, "אנימציה|animation|anime|מצויר"),
    HORROR(Icons.Filled.NightsStay, 270f, "אימה|horror|رعب"),
    SCIFI(Icons.Filled.RocketLaunch, 240f, "מדע בדיוני|sci.?fi|science fiction|פנטזיה|fantasy"),
    ACTION(Icons.Filled.LocalFireDepartment, 15f, "אקשן|action|הרפתק|adventure|أكشن"),
    THRILLER(Icons.Filled.Fingerprint, 230f, "מתח|thriller|mystery"),
    CRIME(Icons.Filled.LocalPolice, 225f, "פשע|crime|בלש|detective"),
    WAR(Icons.Filled.MilitaryTech, 90f, "מלחמה|\\bwar\\b|military"),
    WESTERN(Icons.Filled.Landscape, 30f, "מערבון|western"),
    ROMANCE(Icons.Filled.Favorite, 340f, "רומנט|romance|love|אהבה|رومانس"),
    FAMILY(Icons.Filled.FamilyRestroom, 55f, "משפח|family"),
    DRAMA(Icons.Filled.Theaters, 265f, "דרמה|drama|טלנובל|telenovela|turkish|טורקי"),
    REALITY(Icons.Filled.Videocam, 300f, "ריאליטי|reality"),
    EVENTS(Icons.Filled.Stadium, 160f, "\\bppv\\b|events|אירוע"),
    RADIO(Icons.Filled.Radio, 270f, "רדיו|radio"),
    UHD(Icons.Filled._4k, 200f, "\\b[48]k\\b|\\buhd\\b"),
    SHOPPING(Icons.Filled.ShoppingCart, 40f, "קניות|shop"),
    EDUCATION(Icons.Filled.School, 100f, "חינוך|לימוד|education|learning"),
    WEATHER(Icons.Filled.WbSunny, 50f, "weather|מזג"),
    BUSINESS(Icons.AutoMirrored.Filled.TrendingUp, 180f, "כלכל|business|finance|bloomberg|cnbc"),
    PODCAST(Icons.Filled.Mic, 285f, "פודקאסט|podcast|הסכת"),
    MOVIES(Icons.Filled.LocalMovies, 5f, "סרט|movie|film|cinema|קולנוע|أفلام"),
    SERIES(Icons.Filled.LiveTv, 250f, "סדר|series|מסלסל|مسلسل"),
    GENERAL(Icons.Filled.Tv, 215f, "(?!)");

    val re = Regex(pattern, RegexOption.IGNORE_CASE)
}

/** אמנות לקטגוריה: ז'אנר (סמל וצבע) ומדינה (דגל). ניחוש מקומי מיידי, ו-Claude מדייק אם יש מפתח. */
class CatArt(private val store: JsonStore, private val cfg: () -> Config) {
    data class Art(val genre: Genre, val country: String?, val brand: String? = null)

    val ai = mutableStateMapOf<String, Art>()
    private val persisted: JSONObject = store.read()
    private val mutex = Mutex()

    init {
        persisted.keys().forEach { k ->
            val v = persisted.optString(k).split("|")
            val g = runCatching { Genre.valueOf(v[0]) }.getOrNull() ?: return@forEach
            ai[k] = Art(g, v.getOrNull(1)?.ifEmpty { null }, v.getOrNull(2)?.ifEmpty { null })
        }
    }

    fun key(kind: CatKind, name: String) = "${kind.name}:$name"
    fun art(kind: CatKind, name: String) = ai[key(kind, name)] ?: guess(kind, name)

    suspend fun refine(kind: CatKind, cats: List<Category>) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val c = cfg()
            val todo = cats.map { it.name }.distinct().filter { !ai.containsKey(key(kind, it)) }
            val kindName = when (kind) { CatKind.LIVE -> "live TV"; CatKind.VOD -> "movie"; CatKind.SERIES, CatKind.RADIO -> "TV series" }
            val genres = Genre.entries.joinToString(", ") { it.name }
            for (chunk in todo.chunked(60)) {
                val arr = try {
                    Ai.json(c, Prompts.catArt(kindName, genres) + JSONArray(chunk).toString(), 4000).optJSONArray("results")
                } catch (e: Exception) { null } ?: continue
                val out = HashMap<String, Art>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.str("input")
                    if (name !in chunk) continue
                    val g = runCatching { Genre.valueOf(o.str("genre").uppercase()) }.getOrNull() ?: guess(kind, name).genre
                    out[key(kind, name)] = Art(g, validCountry(o.str("country").uppercase()) ?: guess(kind, name).country,
                        o.str("brand").trim().ifEmpty { null } ?: guess(kind, name).brand)
                }
                withContext(Dispatchers.Main) { ai.putAll(out) }
                synchronized(persisted) {
                    out.forEach { (k, v) -> persisted.put(k, "${v.genre.name}|${v.country.orEmpty()}|${v.brand.orEmpty()}") }
                    store.write(persisted)
                }
            }
        }
    }

    companion object {
        private val iso = Locale.getISOCountries().toSet()
        private val codeFix = mapOf("EN" to "GB", "UK" to "GB", "HE" to "IL", "AR" to null, "KU" to null, "LA" to null, "EX" to null)
        private val countries = listOf(
            "ישראל|israel|עברית|hebrew" to "IL", "united kingdom|british|בריט|אנגלי" to "GB",
            "\\busa?\\b|american|אמריק" to "US", "france|french|צרפת" to "FR", "germany|german|deutsch|גרמנ" to "DE",
            "ital|איטל" to "IT", "spain|españa|spanish|ספרד" to "ES", "turk|טורק" to "TR", "russia|רוס" to "RU",
            "india|הודי" to "IN", "portug|פורטוג" to "PT", "brazil|brasil|ברזיל" to "BR", "netherland|dutch|holland|הולנד" to "NL",
            "greece|greek|יוונ" to "GR", "poland|polish|פולנ" to "PL", "canada|קנד" to "CA", "romania|רומנ" to "RO",
            "ukrain|אוקראינ" to "UA", "korea|קוריאנ" to "KR", "japan|יפנ" to "JP", "morocc|מרוק" to "MA", "egypt|מצרי" to "EG",
        ).map { Regex(it.first, RegexOption.IGNORE_CASE) to it.second }

        fun validCountry(cc: String?): String? {
            if (cc.isNullOrBlank()) return null
            if (codeFix.containsKey(cc)) return codeFix[cc]
            return cc.takeIf { it.length == 2 && it in iso }
        }

        fun guess(kind: CatKind, name: String): Art {
            val g = Genre.entries.firstOrNull { it.re.containsMatchIn(name) }
                ?: when (kind) { CatKind.LIVE -> Genre.GENERAL; CatKind.VOD -> Genre.MOVIES; CatKind.SERIES, CatKind.RADIO -> Genre.SERIES }
            val (cc, _) = Names.splitPrefix(name)
            val country = validCountry(cc) ?: countries.firstOrNull { it.first.containsMatchIn(name) }?.second
                ?: if (kind == CatKind.RADIO) "IL" else null
            return Art(g, country, brands.firstOrNull { it.first.containsMatchIn(name) }?.second)
        }

        /** מותגים ורשתות שמוכרים בקטגוריות IPTV; הלוגו שלהם נמשך מוויקינתונים. */
        private val brands = listOf(
            "bein" to "beIN Sports", "\\bosn\\b" to "OSN", "netflix|נטפליקס" to "Netflix", "disney\\s*\\+|disney plus|דיסני פלוס" to "Disney+",
            "\\bhbo\\b" to "HBO", "\\bmbc\\b" to "MBC Group", "sky sports" to "Sky Sports", "\\bsky\\b" to "Sky Group", "dazn" to "DAZN",
            "espn" to "ESPN", "apple ?tv" to "Apple TV+", "prime video|amazon" to "Amazon Prime Video", "paramount" to "Paramount+",
            "\\bhulu\\b" to "Hulu", "discovery" to "Discovery Channel", "nat ?geo|national geographic" to "National Geographic",
            "cartoon network" to "Cartoon Network", "nickelodeon|\\bnick\\b" to "Nickelodeon", "eurosport" to "Eurosport",
            "\\bbbc\\b" to "BBC", "\\bcnn\\b" to "CNN", "\\bart\\b" to "Arab Radio and Television Network",
            "(?<!\\p{L})(yes|יס)(?!\\p{L})" to "Yes (Israel)", "(?<!\\p{L})(hot|הוט)(?!\\p{L})" to "Hot (Israel)", "ספורט 5|sport ?5" to "Sport 5",
            "(?<!\\p{L})(kan|כאן)(?!\\p{L})" to "Kan (Israel)", "קשת|keshet" to "Keshet 12", "רשת 13|reshet" to "Reshet 13",
        ).map { Regex(it.first, RegexOption.IGNORE_CASE) to it.second }

        fun flag(cc: String): String = cc.uppercase().map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")

        fun brush(g: Genre, name: String): Brush {
            val h = (g.hue + (name.hashCode() and 0x7fffffff) % 24 - 12 + 360) % 360
            return Brush.linearGradient(listOf(Color.hsv(h, 0.55f, 0.46f), Color.hsv((h + 28) % 360, 0.62f, 0.17f)))
        }
    }
}
