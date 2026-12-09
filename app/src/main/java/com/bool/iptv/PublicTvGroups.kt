package com.bool.iptv

import org.json.JSONObject
import java.util.Locale

/** Keep a single channel identity in every country and genre row. */
internal object PublicTvGroups {
    private val iso = Locale.getISOCountries().toSet()
    private val labels = linkedMapOf(
        "sports" to ("ספורט" to "Sports"), "kids" to ("ילדים" to "Kids"),
        "music" to ("מוזיקה" to "Music"), "nature" to ("טבע ובעלי חיים" to "Nature and animals"),
        "documentary" to ("תעודה" to "Documentary"), "news" to ("חדשות" to "News"),
        "movies" to ("סרטים" to "Movies"), "series" to ("סדרות" to "Series"),
        "entertainment" to ("בידור" to "Entertainment"), "comedy" to ("קומדיה" to "Comedy"),
        "animation" to ("אנימציה" to "Animation"), "culture" to ("תרבות" to "Culture"),
        "education" to ("חינוך" to "Education"), "science" to ("מדע" to "Science"),
        "travel" to ("טיולים" to "Travel"), "cooking" to ("אוכל ובישול" to "Cooking"),
        "outdoor" to ("חוץ" to "Outdoor"), "relax" to ("רגיעה" to "Relax"),
        "religious" to ("דת" to "Religion"), "lifestyle" to ("לייף סטייל" to "Lifestyle"),
        "business" to ("כלכלה" to "Business"), "weather" to ("מזג אוויר" to "Weather"),
        "family" to ("משפחה" to "Family"), "auto" to ("רכב" to "Automotive"),
        "classic" to ("קלאסיקה" to "Classics"), "shop" to ("קניות" to "Shopping"),
        "legislative" to ("פרלמנט" to "Legislative"), "general" to ("כללי" to "General"),
        "other" to ("ערוצים אחרים" to "Other channels")
    )
    private val countryNames = iso.associateBy { Locale("",it).getDisplayCountry(Locale.ENGLISH).lowercase(Locale.ROOT) }
    private fun country(ch: Channel, meta: JSONObject?): String? {
        val fromId = ch.epgId.substringBefore('@').substringAfterLast('.', "").uppercase(Locale.ROOT)
        return meta?.optString("country")?.uppercase(Locale.ROOT)?.takeIf { it in iso }
            ?: fromId.takeIf { it in iso }
            ?: countryNames[ch.group.trim().lowercase(Locale.ROOT)]
            ?: CatArt.guess(CatKind.LIVE, ch.group).country?.takeIf { it in iso }
    }
    private fun genre(ch: Channel): String = when(CatArt.guess(CatKind.LIVE, ch.group + " " + ch.name).genre.name) {
        "FOOTBALL","BASKETBALL","TENNIS","MOTOR","FIGHT","SPORTS" -> "sports"
        "KIDS" -> "kids"; "MUSIC" -> "music"; "NATURE" -> "nature"; "DOCU","HISTORY" -> "documentary"
        "NEWS" -> "news"; "MOVIES" -> "movies"; "SERIES","DRAMA","REALITY" -> "series"
        "COMEDY" -> "comedy"; "ANIMATION" -> "animation"; "EDUCATION" -> "education"
        "SCIENCE" -> "science"; "TRAVEL" -> "travel"; "COOKING" -> "cooking"
        "JEWISH","ISLAM","CHRISTIAN" -> "religious"; "LIFESTYLE" -> "lifestyle"
        "WEATHER" -> "weather"; "BUSINESS" -> "business"; "FAMILY" -> "family"
        else -> if (PlusCatalog.isVisual(ch)) "entertainment" else "other"
    }
    fun split(channels: List<Channel>, metadata: Map<String, JSONObject>): Pair<List<Category>, Map<String, MutableList<Channel>>> {
        val rows = linkedMapOf<String, MutableList<Channel>>()
        val cats = linkedMapOf<String, Category>()
        fun add(id: String, name: String) { cats.putIfAbsent(id, Category(id,name)) }
        for (ch in channels) {
            val meta = metadata[ch.epgId.substringBefore('@').lowercase(Locale.ROOT)]
            val ids = linkedSetOf<String>()
            val cc = country(ch,meta)
            if (cc != null && cc != "IL") {
                val id = "plus:world:country:$cc"
                add(id, "$cc · ${Locale("",cc).getDisplayCountry(Locale.forLanguageTag(I18n.code))}")
                ids.add(id)
            }
            val arr = meta?.optJSONArray("categories")
            val genres = (0 until (arr?.length() ?: 0)).mapNotNull { arr?.optString(it)?.takeIf(labels::containsKey) }.toMutableSet()
            val inferred = genre(ch)
            if (genres.isEmpty() || inferred == "nature") genres.add(inferred)
            for (g in genres) {
                val id = "plus:world:genre:$g"
                val label = labels.getValue(g)
                add(id,tr(label.first,label.second)); ids.add(id)
            }
            val shared = ch.copy(categoryIds=ids.toList())
            for (id in ids) rows.getOrPut(id) { mutableListOf() }.add(shared)
        }
        val ordered = cats.values.sortedWith(compareBy<Category> { if (it.id.contains(":genre:")) 0 else 1 }
            .thenBy { if (it.id.contains(":genre:")) labels.keys.indexOf(it.id.substringAfterLast(':')) else 0 }.thenBy { it.name })
        return ordered to rows
    }
}
