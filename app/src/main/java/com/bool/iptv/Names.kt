package com.bool.iptv

import java.text.Normalizer

/** ניקוי ונרמול של שמות ערוצים כפי שהם מגיעים מספקי IPTV. */
object Names {
    private val countryWords: Map<String, String?> = mapOf(
        "HEB" to "IL", "ISR" to "IL", "ENG" to "GB", "USA" to "US", "UK" to "GB", "ARA" to null, "ARB" to null,
        "RUS" to "RU", "FRA" to "FR", "GER" to "DE", "ITA" to "IT", "ESP" to "ES", "TUR" to "TR", "POR" to "PT",
    )
    private val prefixRe = Regex("""^\s*[\[(|]?\s*([A-Za-z]{2,3})\s*[\])|:]\s*[-|:]?\s*""")
    private val tagRe = Regex("""\b(?:f?hd|uhd|sd|hq|lq|[48]k|hevc|h\.?26[45]|\d{3,4}p|\d{2}fps|backup|bkp|raw|vip|multi|direct|live|tv)\b""", RegexOption.IGNORE_CASE)
    private val qualRe = Regex("""\b(?:f?hd|uhd|sd|hq|lq|[48]k|hevc|h\.?26[45]|\d{3,4}p|\d{2}fps|backup|bkp|raw|vip)\b""", RegexOption.IGNORE_CASE)
    private val brackets = Regex("""[\[({][^\])}]*[\])}]""")
    private val nonWord = Regex("""[^\p{L}\p{N}]+""")
    private val spaces = Regex("""\s+""")

    fun splitPrefix(name: String): Pair<String?, String> {
        var n = name
        var country: String? = null
        repeat(3) {
            val m = prefixRe.find(n) ?: return country to n.trim()
            val code = m.groupValues[1].uppercase()
            if (code.length == 3 && !countryWords.containsKey(code)) return country to n.trim()
            if (country == null) country = if (countryWords.containsKey(code)) countryWords[code] else code
            n = n.substring(m.range.last + 1)
        }
        return country to n.trim()
    }

    fun norm(s: String): String {
        var t = Normalizer.normalize(s, Normalizer.Form.NFKC).lowercase()
        t = brackets.replace(t, " ").replace("&", " and ").replace("+", " plus ")
        t = tagRe.replace(t, " ")
        t = nonWord.replace(t, " ")
        return spaces.replace(t, " ").trim()
    }

    fun key(s: String) = norm(s).replace(" ", "")

    fun cleanTitle(s: String): String {
        var t = brackets.replace(s, " ")
        t = t.replace(Regex("[|★☆✦⋆•#=*]+"), " ")
        t = qualRe.replace(t, " ")
        t = spaces.replace(t, " ").trim(' ', '-', ':')
        return t.ifEmpty { s.trim() }
    }

    private val providerTag = Regex(
        "^\\s*(?:(?:vod|series|serie|movies?|films?|netflix|nf|amazon|hbo|disney\\+?|apple|4k|uhd|fhd|hd|multi|sub|dub|tr|ar|en|he|il)\\s*[:|\\-–]\\s*)+",
        RegexOption.IGNORE_CASE,
    )

    /** מסיר תגיות ספק בתחילת שם ("Vod: ", "NF - ", "TR | "). */
    fun stripTags(s: String) = providerTag.replace(s, "").trim().ifEmpty { s.trim() }

    fun cleanCat(s: String) = spaces.replace(s.replace(Regex("[|★#=*]+"), " "), " ").trim()
}
